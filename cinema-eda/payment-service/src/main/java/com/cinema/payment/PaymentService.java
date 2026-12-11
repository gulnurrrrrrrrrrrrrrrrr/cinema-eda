package com.cinema.payment;

import com.cinema.common.events.EventTypes;
import com.cinema.common.events.Topics;
import com.cinema.common.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    public record PaymentSucceeded(UUID paymentId, UUID bookingId, long userId, BigDecimal amount) {
    }

    public record PaymentFailed(UUID bookingId, long userId, BigDecimal amount, String reason) {
    }

    public record PaymentRefunded(UUID paymentId, UUID bookingId, long userId, BigDecimal amount) {
    }

    private final PaymentRepository payments;
    private final OutboxWriter outbox;
    private final Set<Long> declinedUsers;
    private final BigDecimal maxAmount;

    public PaymentService(PaymentRepository payments, OutboxWriter outbox,
                          @Value("${payment.declined-users}") Set<Long> declinedUsers,
                          @Value("${payment.max-amount}") BigDecimal maxAmount) {
        this.payments = payments;
        this.outbox = outbox;
        this.declinedUsers = declinedUsers;
        this.maxAmount = maxAmount;
    }

    /** BookingCreated -> списать деньги (имитация) -> PaymentSucceeded | PaymentFailed. */
    @Transactional
    public void charge(UUID bookingId, long userId, BigDecimal amount) {
        if (payments.findByBookingId(bookingId).isPresent()) {
            log.info("Платёж по брони {} уже существует - повторно не списываем", bookingId);
            return;
        }
        String failure = null;
        if (declinedUsers.contains(userId)) {
            failure = "банк отклонил карту пользователя " + userId;
        } else if (amount.compareTo(maxAmount) > 0) {
            failure = "сумма " + amount + " превышает лимит " + maxAmount;
        }
        Payment p = payments.save(Payment.of(bookingId, userId, amount, failure));
        if (failure == null) {
            outbox.write(Topics.PAYMENT_EVENTS, EventTypes.PAYMENT_SUCCEEDED, 1, bookingId.toString(),
                    new PaymentSucceeded(p.getId(), bookingId, userId, amount));
            log.info("Оплата {} ₸ по брони {} прошла (платёж {})", amount, bookingId, p.getId());
        } else {
            outbox.write(Topics.PAYMENT_EVENTS, EventTypes.PAYMENT_FAILED, 1, bookingId.toString(),
                    new PaymentFailed(bookingId, userId, amount, failure));
            log.warn("Оплата по брони {} отклонена: {}", bookingId, failure);
        }
    }

    /** BookingCancelled -> компенсация: вернуть деньги, если они были списаны. */
    @Transactional
    public void refundIfPaid(UUID bookingId, String reason) {
        payments.findByBookingId(bookingId).ifPresentOrElse(p -> {
            if (Payment.PAID.equals(p.getStatus())) {
                p.refund();
                payments.save(p);
                outbox.write(Topics.PAYMENT_EVENTS, EventTypes.PAYMENT_REFUNDED, 1, bookingId.toString(),
                        new PaymentRefunded(p.getId(), bookingId, p.getUserId(), p.getAmount()));
                log.warn("Компенсация: бронь {} отменена ({}) -> возврат {} ₸", bookingId, reason, p.getAmount());
            } else {
                log.info("Бронь {} отменена ({}), платёж {} - возвращать нечего", bookingId, reason, p.getStatus());
            }
        }, () -> log.info("Бронь {} отменена ({}) до оплаты - возвращать нечего", bookingId, reason));
    }
}
