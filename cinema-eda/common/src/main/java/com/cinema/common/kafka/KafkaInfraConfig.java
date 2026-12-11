package com.cinema.common.kafka;

import com.cinema.common.events.NonRetryableEventException;
import com.cinema.common.events.Topics;
import com.cinema.common.tracing.CorrelationId;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Configuration
@EnableScheduling
public class KafkaInfraConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaInfraConfig.class);

    /**
     * Топики создаются при старте (KafkaAdmin создаёт отсутствующие):
     * 3 партиции (параллелизм до 3 консьюмеров в группе), replication factor 3,
     * min.insync.replicas=2 (вместе с acks=all: запись подтверждена минимум двумя брокерами).
     */
    @Bean
    public KafkaAdmin.NewTopics topics(@Value("${kafka.topics.partitions:3}") int partitions,
                                       @Value("${kafka.topics.replicas:3}") short replicas,
                                       @Value("${kafka.topics.min-insync:2}") String minInsync) {
        List<NewTopic> list = new ArrayList<>();
        for (String topic : Topics.ALL) {
            for (String name : List.of(topic, topic + Topics.DLT_SUFFIX)) {
                list.add(TopicBuilder.name(name).partitions(partitions).replicas(replicas)
                        .config("min.insync.replicas", minInsync).build());
            }
        }
        return new KafkaAdmin.NewTopics(list.toArray(NewTopic[]::new));
    }

    /**
     * Обработка ошибок консьюмеров:
     * - временная ошибка (БД недоступна и т.п.) -> 4 повтора с экспоненциальной задержкой 1с, 2с, 4с, 8с;
     * - после исчерпания повторов или сразу для NonRetryableEventException -> в DLQ (topic.DLT).
     * Ключ сообщения сохраняется, партиция выбирается Kafka по ключу.
     */
    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(record.topic() + Topics.DLT_SUFFIX, -1));
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(4);
        backOff.setInitialInterval(1000);
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(10_000);

        DefaultErrorHandler handler = new DefaultErrorHandler((record, ex) -> {
            log.error("Сообщение {}-{}@{} отправлено в DLQ {}: {}", record.topic(), record.partition(),
                    record.offset(), record.topic() + Topics.DLT_SUFFIX, rootMessage(ex));
            recoverer.accept(record, ex);
        }, backOff);
        handler.addNotRetryableExceptions(NonRetryableEventException.class);
        handler.setRetryListeners((record, ex, attempt) ->
                log.warn("Попытка {} обработки {}-{}@{} не удалась: {} (повтор с экспоненциальной задержкой)",
                        attempt, record.topic(), record.partition(), record.offset(), rootMessage(ex)));
        return handler;
    }

    /** Достаёт correlationId из заголовка Kafka-сообщения и кладёт в MDC на время обработки. */
    @Bean
    public RecordInterceptor<Object, Object> correlationRecordInterceptor() {
        return new RecordInterceptor<>() {
            @Override
            public ConsumerRecord<Object, Object> intercept(ConsumerRecord<Object, Object> record,
                                                            Consumer<Object, Object> consumer) {
                Header header = record.headers().lastHeader(CorrelationId.KAFKA_HEADER);
                CorrelationId.set(header == null ? null : new String(header.value(), StandardCharsets.UTF_8));
                return record;
            }

            @Override
            public void afterRecord(ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
                CorrelationId.clear();
            }
        };
    }

    static String rootMessage(Throwable ex) {
        Throwable t = ex;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }
}
