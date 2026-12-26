package com.swiftride.paymentservice.Handlers;

import com.swiftride.paymentservice.DTOs.PaymentResponse;
import com.swiftride.paymentservice.Entities.Payment;
import com.swiftride.paymentservice.Enums.PaymentStatus;
import com.swiftride.paymentservice.Repositories.PaymentRepository;
import com.swiftride.paymentservice.Services.PaymentIdempotencyService;
import com.swiftride.paymentservice.strategies.implementations.RazorpayPaymentStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RazorpayOrderRetryTests {
    private final PaymentRepository repository = mock(PaymentRepository.class);
    private final PaymentIdempotencyService locks = mock(PaymentIdempotencyService.class);
    private final RazorpayPaymentStrategy strategy = new RazorpayPaymentStrategy();
    private final Payment payment = new Payment();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(strategy, "paymentRepository", repository);
        ReflectionTestUtils.setField(strategy, "paymentIdempotencyService", locks);
        payment.setOrderId("order_1");
        payment.setUserId("user-1");
        payment.setTotalAmount(500.0);
        when(repository.findByRideId("ride-1")).thenReturn(Optional.of(payment));
    }

    private HttpStatus refusal(String userId) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> strategy.createOrder(userId, 500.0, "ride-1", "captain-1"));
        return (HttpStatus) e.getStatusCode();
    }

    @Test
    void retryGetsTheSameOrder() {
        PaymentResponse response = strategy.createOrder("user-1", 500.0, "ride-1", "captain-1");

        assertEquals("order_1", response.getRazorpayOrder().getId());
        assertEquals(50000L, response.getRazorpayOrder().getAmount());
        verify(repository, never()).save(any());
    }

    @Test
    void aPaidRideIsNotOfferedAgain() {
        payment.setStatus(PaymentStatus.success);
        assertEquals(HttpStatus.CONFLICT, refusal("user-1"));
    }

    @Test
    void anotherUserCannotReuseTheOrder() {
        assertEquals(HttpStatus.FORBIDDEN, refusal("user-2"));
    }

    @Test
    void aSecondSimultaneousRequestCreatesNothing() {
        when(repository.findByRideId("ride-1")).thenReturn(Optional.empty());
        assertEquals(HttpStatus.CONFLICT, refusal("user-1"));
        verify(repository, never()).save(any());
    }
}
