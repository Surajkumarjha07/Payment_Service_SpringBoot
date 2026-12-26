package com.swiftride.paymentservice.Repositories;

import com.swiftride.paymentservice.Entities.Payment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.swiftride.paymentservice.Enums.PaymentStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, String> {
    Optional<Payment> findByRideId(String rideId);
    Optional<Payment> findByOrderId(String rideId);
    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    // returns 0 if the payment was already marked successful
    @Transactional
    @Modifying
    @Query("update Payment p set p.status = com.swiftride.paymentservice.Enums.PaymentStatus.success, " +
            "p.paymentId = :paymentId, p.eventSent = false where p.id = :id " +
            "and p.status <> com.swiftride.paymentservice.Enums.PaymentStatus.success")
    int markSuccess(@Param("id") Long id, @Param("paymentId") String paymentId);

    @Transactional
    @Modifying
    @Query("update Payment p set p.eventSent = true where p.id = :id")
    void markEventSent(@Param("id") Long id);

    // successful payments whose event has not reached Kafka yet
    List<Payment> findByStatusAndEventSentFalse(PaymentStatus status);

    List<Payment> findByStatusAndCreatedAtAfter(PaymentStatus status, Instant since);
}
