package com.cinema.seat;

import com.cinema.common.tracing.CorrelationId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Задача по расписанию: каждые 5 секунд освобождает места с истёкшим удержанием. */
@Component
public class HoldExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(HoldExpiryJob.class);

    private final HoldService holds;

    public HoldExpiryJob(HoldService holds) {
        this.holds = holds;
    }

    @Scheduled(fixedDelayString = "${seat.expiry-check-interval-ms}", initialDelay = 10_000)
    public void run() {
        CorrelationId.set("expiry-" + CorrelationId.newId());
        try {
            int released = holds.releaseExpiredHolds();
            if (released > 0) {
                log.info("Задача истечения удержаний: освобождено мест: {}", released);
            }
        } catch (Exception e) {
            log.warn("Задача истечения удержаний не выполнена: {}", e.getMessage());
        } finally {
            CorrelationId.clear();
        }
    }
}
