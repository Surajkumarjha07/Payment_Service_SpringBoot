package com.swiftride.paymentservice.strategies.implementations;

import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.swiftride.paymentservice.DTOs.PaymentResponse;
import com.swiftride.paymentservice.Entities.Payment;
import com.swiftride.paymentservice.Enums.PaymentStatus;
import com.swiftride.paymentservice.Repositories.PaymentRepository;
import com.swiftride.paymentservice.Services.PaymentIdempotencyService;
import com.swiftride.paymentservice.strategies.interfaces.PaymentStrategy;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Optional;

@Component
public class RazorpayPaymentStrategy implements PaymentStrategy {

    @Autowired
    RazorpayClient razorpayClient;

    @Autowired
    PaymentRepository paymentRepository;

    @Autowired
    PaymentIdempotencyService paymentIdempotencyService;

    @Override
    public PaymentResponse createOrder(String userId, Double fare, String rideId, String captainId) {
        String idempotencyKey = paymentIdempotencyService.createIdempotencyKey(rideId, userId);

        // a retry reuses the order already made for this ride, however long ago that was
        Optional<Payment> existingPayment = paymentRepository.findByRideId(rideId);

        if (existingPayment.isPresent()) {
            return reuseOrder(existingPayment.get(), userId);
        }

        // short lock, so two simultaneous requests cannot each create an order
        if (!paymentIdempotencyService.claimIdempotencyKey(idempotencyKey, Duration.ofSeconds(30))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "payment is already being started, try again!");
        }

        double platformCommission = Math.round((float) (fare * 0.20));
        double captainCommission = Math.round((float) (fare - platformCommission));

        JSONObject options = new JSONObject();

        options.put("amount", fare * 100);
        options.put("currency", "INR");
        options.put("payment_capture", 1);

        try {
            Order order = razorpayClient.orders.create(options);

            Payment payment = new Payment();

            payment.setOrderId(order.get("id"));
            payment.setUserId(userId);
            payment.setRideId(rideId);
            payment.setCaptainId(captainId);
            payment.setCaptainCommission(captainCommission);
            payment.setTotalAmount(fare);
            payment.setPlatformCommission(platformCommission);
            payment.setIdempotencyKey(idempotencyKey);
            payment.setStatus(PaymentStatus.pending);

            Payment savedOrder = paymentRepository.save(payment);

            PaymentResponse.RazorpayOrderDetails razorpayOrderDetails = new PaymentResponse.RazorpayOrderDetails(
                    order.get("id"),
                    order.get("amount"),
                    order.get("currency"),
                    order.get("status")
            );

            return PaymentResponse.of(razorpayOrderDetails, savedOrder);
        }
        catch (RazorpayException e) {
            throw new RuntimeException("Error in create-order service: " + e.getMessage(), e);
        }
        finally {
            // the saved payment now guards against duplicates; after a failure the user can retry at once
            paymentIdempotencyService.evictKey(idempotencyKey);
        }
    }

    private PaymentResponse reuseOrder(Payment payment, String userId) {
        if (!payment.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "this payment belongs to another user!");
        }

        if (payment.getStatus() == PaymentStatus.success) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "this ride is already paid!");
        }

        PaymentResponse.RazorpayOrderDetails razorpayOrderDetails = new PaymentResponse.RazorpayOrderDetails(
                payment.getOrderId(),
                Math.round(payment.getTotalAmount() * 100),
                "INR",
                "created"
        );

        return PaymentResponse.of(razorpayOrderDetails, payment);
    }

    @Override
    public String getProviderName() {
        return "razorpay";
    }
}
