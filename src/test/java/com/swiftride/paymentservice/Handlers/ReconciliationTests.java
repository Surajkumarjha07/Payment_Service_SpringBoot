package com.swiftride.paymentservice.Handlers;

import com.razorpay.OrderClient;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.swiftride.paymentservice.Entities.Payment;
import com.swiftride.paymentservice.Enums.PaymentStatus;
import com.swiftride.paymentservice.Repositories.PaymentRepository;
import com.swiftride.paymentservice.Services.PaymentReconciliationService;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReconciliationTests {
    private final PaymentRepository repository = mock(PaymentRepository.class);
    private final PaymentDoneHandler handler = mock(PaymentDoneHandler.class);
    private final OrderClient orders = mock(OrderClient.class);
    private final Payment first = payment("order_1");
    private final Payment second = payment("order_2");
    private PaymentReconciliationService service;

    private static Payment payment(String orderId) {
        Payment payment = new Payment();
        payment.setOrderId(orderId);
        payment.setTotalAmount(500.0);
        return payment;
    }

    private static com.razorpay.Payment attempt(String status, int amount) throws Exception {
        com.razorpay.Payment attempt = mock(com.razorpay.Payment.class);
        when(attempt.toJson()).thenReturn(new JSONObject().put("id", "pay_" + status).put("status", status).put("amount", amount));
        return attempt;
    }

    @BeforeEach
    void setUp() {
        RazorpayClient client = mock(RazorpayClient.class);
        client.orders = orders;
        service = new PaymentReconciliationService(client, repository, handler);
        when(repository.findByStatusAndCreatedAtAfter(eq(PaymentStatus.pending), any())).thenReturn(List.of(first, second));
    }

    @Test
    void settlesOnlyACapturedPaymentOfTheRightAmount() throws Exception {
        List<com.razorpay.Payment> paid = List.of(attempt("failed", 50000), attempt("captured", 50000));
        List<com.razorpay.Payment> wrongAmount = List.of(attempt("captured", 100));
        when(orders.fetchPayments("order_1")).thenReturn(paid);
        when(orders.fetchPayments("order_2")).thenReturn(wrongAmount);

        service.reconcilePendingPayments();

        verify(handler).settle(first, "pay_captured");
        verifyNoMoreInteractions(handler);
    }

    @Test
    void oneFailedCheckDoesNotStopTheRest() throws Exception {
        List<com.razorpay.Payment> paid = List.of(attempt("captured", 50000));
        when(orders.fetchPayments("order_1")).thenThrow(new RazorpayException("timeout"));
        when(orders.fetchPayments("order_2")).thenReturn(paid);

        service.reconcilePendingPayments();

        verify(handler).settle(second, "pay_captured");
    }
}
