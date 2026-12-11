package com.cinema.payment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByBookingId(UUID bookingId);

    List<Payment> findTop100ByUserIdOrderByCreatedAtDesc(Long userId);

    List<Payment> findTop100ByOrderByCreatedAtDesc();
}
