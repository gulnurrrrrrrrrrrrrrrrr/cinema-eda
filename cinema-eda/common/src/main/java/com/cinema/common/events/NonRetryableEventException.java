package com.cinema.common.events;

/**
 * "Ядовитое" сообщение: битый JSON, нарушение схемы, неизвестный тип.
 * Повторять бессмысленно - error handler сразу отправляет его в DLQ (topic.DLT).
 */
public class NonRetryableEventException extends RuntimeException {
    public NonRetryableEventException(String message) {
        super(message);
    }
}
