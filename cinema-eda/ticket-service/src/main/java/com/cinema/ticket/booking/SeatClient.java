package com.cinema.ticket.booking;

import com.cinema.common.tracing.CorrelationId;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Единственный СИНХРОННЫЙ вызов между сервисами: ticket-service -> seat-service "удержать место".
 * Он синхронный, потому что пользователь должен сразу узнать, свободно ли место (201 или 409).
 *
 * Защита вызова:
 *  - таймауты: connect 1 с, read 2 с (не висим на медленном сервисе);
 *  - retry: 3 попытки, экспоненциальная задержка 200 мс * 2^n со случайным jitter ±50%
 *    (повтор безопасен - удержание идемпотентно по bookingId);
 *  - circuit breaker: если >=50% из последних 10 вызовов упали (таймаут/5xx/нет соединения),
 *    цепь размыкается на 10 с и запросы сразу получают 503, не нагружая больной сервис.
 * Ответы 409/404 - это бизнес-результат, а не сбой: на circuit breaker они не влияют.
 */
@Component("seatServiceCircuit")
public class SeatClient implements HealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(SeatClient.class);

    public record HoldRequest(UUID bookingId, long showId, String seat, long userId) {
    }

    public record HoldResponse(UUID bookingId, long showId, String seat, String status, Instant expiresAt) {
    }

    private final RestClient rest;
    private final ObjectMapper mapper;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;

    public SeatClient(RestClient.Builder builder, ObjectMapper mapper,
                      @Value("${seat-service.url}") String url,
                      @Value("${seat-service.connect-timeout}") Duration connectTimeout,
                      @Value("${seat-service.read-timeout}") Duration readTimeout) {
        this.mapper = mapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        this.rest = builder.baseUrl(url).requestFactory(factory)
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().set(CorrelationId.HEADER, CorrelationId.current()); // трассировка
                    return execution.execute(request, body);
                })
                .build();

        this.circuitBreaker = CircuitBreaker.of("seat-service", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .permittedNumberOfCallsInHalfOpenState(2)
                .recordException(SeatClient::isTransientFailure)
                .build());
        this.retry = Retry.of("seat-service", RetryConfig.custom()
                .maxAttempts(3)
                .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(Duration.ofMillis(200), 2.0, 0.5))
                .retryOnException(SeatClient::isTransientFailure)
                .build());

        retry.getEventPublisher().onRetry(e -> log.warn("Retry #{} вызова seat-service через {} мс (с jitter): {}",
                e.getNumberOfRetryAttempts(), e.getWaitInterval().toMillis(), e.getLastThrowable().toString()));
        circuitBreaker.getEventPublisher().onStateTransition(e ->
                log.warn("Circuit breaker seat-service: {}", e.getStateTransition()));
    }

    public HoldResponse hold(UUID bookingId, long showId, String seat, long userId) {
        Supplier<HoldResponse> call = () -> rest.post().uri("/holds")
                .body(new HoldRequest(bookingId, showId, seat, userId))
                .retrieve()
                .onStatus(s -> s.value() == 409, (req, res) -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, message(res));
                })
                .onStatus(s -> s.value() == 404 || s.value() == 400, (req, res) -> {
                    throw new ResponseStatusException(HttpStatus.valueOf(res.getStatusCode().value()), message(res));
                })
                .body(HoldResponse.class);
        Supplier<HoldResponse> protectedCall =
                Retry.decorateSupplier(retry, CircuitBreaker.decorateSupplier(circuitBreaker, call));
        try {
            return protectedCall.get();
        } catch (CallNotPermittedException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "seat-service временно недоступен (circuit breaker OPEN), повторите позже");
        } catch (RestClientException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "seat-service не ответил после 3 попыток: " + rootMessage(e));
        }
    }

    /**
     * Временный сбой = имеет смысл повторить и он считается отказом для circuit breaker:
     * нет соединения / таймаут (в т.ч. таймаут чтения тела ответа) / 5xx.
     * 409 и 404 - это бизнес-ответы, а не сбой.
     */
    static boolean isTransientFailure(Throwable e) {
        if (e instanceof ResourceAccessException || e instanceof HttpServerErrorException) {
            return true;
        }
        return e instanceof RestClientException && e.getCause() instanceof IOException;
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }

    /** Компенсация, если бронь не удалось сохранить. Без повторов: потерянное удержание всё равно истечёт. */
    public void releaseQuietly(UUID bookingId) {
        try {
            rest.delete().uri("/holds/{id}", bookingId).retrieve().toBodilessEntity();
            log.info("Удержание места для брони {} снято (компенсация)", bookingId);
        } catch (Exception e) {
            log.warn("Не удалось снять удержание {} ({}), оно истечёт по таймеру", bookingId, e.getMessage());
        }
    }

    public Map<String, Object> state() {
        CircuitBreaker.Metrics m = circuitBreaker.getMetrics();
        return Map.of("state", circuitBreaker.getState().name(),
                "failureRate", m.getFailureRate(),
                "bufferedCalls", m.getNumberOfBufferedCalls(),
                "failedCalls", m.getNumberOfFailedCalls(),
                "notPermittedCalls", m.getNumberOfNotPermittedCalls());
    }

    @Override
    public Health health() {
        CircuitBreaker.State s = circuitBreaker.getState();
        Health.Builder b = s == CircuitBreaker.State.CLOSED ? Health.up() : Health.status("DEGRADED")
                .withDetail("impact", "новые бронирования временно отклоняются с 503, остальное работает");
        return b.withDetails(state()).build();
    }

    private String message(ClientHttpResponse res) throws IOException {
        byte[] body = res.getBody().readAllBytes();
        try {
            JsonNode node = mapper.readTree(body);
            return node.path("message").asText(new String(body));
        } catch (Exception e) {
            return new String(body);
        }
    }
}
