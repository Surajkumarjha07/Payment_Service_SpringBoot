package com.swiftride.paymentservice.strategies.implementations;

import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.swiftride.paymentservice.DTOs.PaymentResponse;
import com.swiftride.paymentservice.Entities.Payment;
import com.swiftride.paymentservice.Enums.PaymentStatus;
import com.swiftride.paymentservice.Repositories.PaymentRepository;
import com.swiftride.paymentservice.strategies.interfaces.PaymentStrategy;
import io.github.surajkumarjha07.idempotency_core.annotation.Idempotent;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Component
public class RazorpayPaymentStrategy implements PaymentStrategy {

    @Autowired
    RazorpayClient razorpayClient;

    @Autowired
    PaymentRepository paymentRepository;

    @Override
    @Idempotent(key = "#userId + ':' + #rideId", ttl = 10, timeUnit = TimeUnit.MINUTES)
    public PaymentResponse createOrder(String userId, Double fare, String rideId, String captainId) {
        // @Idempotent forgets a request after its ttl; the saved payment does not
        Optional<Payment> existingPayment = paymentRepository.findByRideId(rideId);

        if (existingPayment.isPresent()) {
            return reuseOrder(existingPayment.get(), userId);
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
