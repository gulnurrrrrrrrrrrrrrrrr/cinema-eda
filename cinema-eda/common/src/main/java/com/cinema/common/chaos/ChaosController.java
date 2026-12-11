package com.cinema.common.chaos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Инструмент для демонстрации отказов: искусственная задержка обработки ("медленный сервис").
 *  POST /admin/chaos?delayMs=3000  - включить задержку
 *  POST /admin/chaos?delayMs=0     - выключить
 * Сервисы вызывают ChaosController.maybeDelay() в обработчиках запросов/событий.
 */
@RestController
@RequestMapping("/admin/chaos")
public class ChaosController {

    private static final Logger log = LoggerFactory.getLogger(ChaosController.class);
    private static final AtomicLong DELAY_MS = new AtomicLong(0);

    @PostMapping
    public Map<String, Object> set(@RequestParam long delayMs) {
        DELAY_MS.set(Math.max(0, delayMs));
        log.warn("CHAOS: искусственная задержка = {} мс", delayMs);
        return get();
    }

    @GetMapping
    public Map<String, Object> get() {
        return Map.of("delayMs", DELAY_MS.get());
    }

    public static void maybeDelay() {
        long ms = DELAY_MS.get();
        if (ms > 0) {
            log.warn("CHAOS: замедляем обработку на {} мс", ms);
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
