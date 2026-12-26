package com.swiftride.paymentservice.Services;

import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.swiftride.paymentservice.Entities.Payment;
import com.swiftride.paymentservice.Enums.PaymentStatus;
import com.swiftride.paymentservice.Handlers.PaymentDoneHandler;
import com.swiftride.paymentservice.Repositories.PaymentRepository;
import org.json.JSONObject;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

// asks Razorpay about unpaid rides, for payments the browser never reported; needs no public URL
@Service
public class PaymentReconciliationService {
    private static final Duration LOOK_BACK = Duration.ofHours(24);

    private final RazorpayClient razorpayClient;
    private final PaymentRepository paymentRepository;
    private final PaymentDoneHandler paymentDoneHandler;

    public PaymentReconciliationService(RazorpayClient razorpayClient, PaymentRepository paymentRepository, PaymentDoneHandler paymentDoneHandler) {
        this.razorpayClient = razorpayClient;
        this.paymentRepository = paymentRepository;
        this.paymentDoneHandler = paymentDoneHandler;
    }

    @Scheduled(fixedDelayString = "${payment.reconcile.delay-ms:60000}", initialDelayString = "${payment.reconcile.delay-ms:60000}")
    public void reconcilePendingPayments() {
        paymentRepository.findByStatusAndCreatedAtAfter(PaymentStatus.pending, Instant.now().minus(LOOK_BACK))
                .forEach(this::reconcile);
    }

    private void reconcile(Payment payment) {
        try {
            for (com.razorpay.Payment attempt : razorpayClient.orders.fetchPayments(payment.getOrderId())) {
                JSONObject details = attempt.toJson();

                if ("captured".equals(details.optString("status"))
                        && details.getLong("amount") == Math.round(payment.getTotalAmount() * 100)) {
                    paymentDoneHandler.settle(payment, details.getString("id"));
                    return;
                }
            }
        }
        catch (RazorpayException | RuntimeException e) {
            // one failure must not stop the others; it is checked again on the next run
            System.out.println("could not check payment for ride " + payment.getRideId() + ": " + e.getMessage());
        }
    }
}
