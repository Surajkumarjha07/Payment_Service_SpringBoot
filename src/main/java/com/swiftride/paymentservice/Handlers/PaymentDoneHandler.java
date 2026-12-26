package com.swiftride.paymentservice.Handlers;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.razorpay.RazorpayException;
import com.razorpay.Utils;
import com.swiftride.paymentservice.DTOs.OrderDTO;
import com.swiftride.paymentservice.DTOs.PaymentDoneDTO;
import com.swiftride.paymentservice.Entities.Payment;
import com.swiftride.paymentservice.Enums.PaymentStatus;
import com.swiftride.paymentservice.Repositories.PaymentRepository;
import com.swiftride.paymentservice.Services.KafkaProducerService;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

@Service
public class PaymentDoneHandler {

    @Autowired
    PaymentRepository paymentRepository;

    @Autowired
    KafkaProducerService kafkaProducerService;

    @Autowired
    ObjectMapper objectMapper;

    @Value("${razorpay.key.RAZORPAY_KEY_SECRET}")
    String razorpayKeySecret;

    public void handle (PaymentDoneDTO message) {
        try {
            Optional<Payment> existingPayment = paymentRepository.findByRideId(message.getRideId());

            if (existingPayment.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no payment exists for this ride!");
            }

            Payment payment = existingPayment.get();

            if (!payment.getUserId().equals(message.getUserId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "this payment belongs to another user!");
            }

            // a repeated request succeeds but must not credit the captain twice
            if (payment.getStatus() == PaymentStatus.success) {
                return;
            }

            if (message.getPaymentId() == null || message.getOrderId() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payment ID and order ID are required!");
            }

            // the payment stays pending, so a forged request cannot affect the real one
            if (!isSignatureValid(payment.getOrderId(), message)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid payment signature!");
            }

            settle(payment, message.getPaymentId());
        }
        catch (ResponseStatusException e) {
            throw e;
        }
        catch (Exception e) {
            throw new RuntimeException("Something went wrong while handling payment-done handler!" + e.getMessage(), e);
        }
    }

    // marks a verified payment successful and tells the other services; safe to call more than once
    public void settle (Payment payment, String paymentId) {
        // atomic, so of two simultaneous requests only one publishes the event
        if (paymentRepository.markSuccess(payment.getId(), paymentId) == 0) {
            return;
        }

        // changed only after the update: doing it earlier makes JPA save it first, and the update then matches nothing
        payment.setPaymentId(paymentId);
        payment.setStatus(PaymentStatus.success);
        payment.setEventSent(false);

        publishSettled(payment);
    }

    // picks up events that were not sent, because Kafka was down or the service stopped in between
    @Scheduled(fixedDelay = 10000)
    public void resendUnsentEvents () {
        paymentRepository.findByStatusAndEventSentFalse(PaymentStatus.success).forEach(this::publishSettled);
    }

    // may send an event twice, so consumers must cope with repeats
    private void publishSettled (Payment payment) {
        try {
            PaymentDoneDTO event = new PaymentDoneDTO();

            event.setFare(payment.getTotalAmount());
            event.setPaymentId(payment.getPaymentId());
            event.setOrderId(payment.getOrderId());
            event.setOrder(toOrderDTO(payment));
            event.setUserId(payment.getUserId());
            event.setRideId(payment.getRideId());
            event.setCaptainId(payment.getCaptainId());

            kafkaProducerService.sendMessage("payment-settled", objectMapper.writeValueAsString(event));
            paymentRepository.markEventSent(payment.getId());
        }
        catch (Exception e) {
            // the payment is recorded either way; the event stays queued
            System.out.println("payment-settled not sent for ride " + payment.getRideId() + ", will retry: " + e.getMessage());
        }
    }

    // uses the order ID we stored, so a signature from another order cannot be reused
    private boolean isSignatureValid(String storedOrderId, PaymentDoneDTO message) throws RazorpayException {
        if (message.getRazorpaySignature() == null) {
            return false;
        }

        JSONObject attributes = new JSONObject();
        attributes.put("razorpay_order_id", storedOrderId);
        attributes.put("razorpay_payment_id", message.getPaymentId());
        attributes.put("razorpay_signature", message.getRazorpaySignature());

        return Utils.verifyPaymentSignature(attributes, razorpayKeySecret);
    }

    // built from the database because the order in the message comes from the browser
    private OrderDTO toOrderDTO(Payment payment) {
        OrderDTO order = new OrderDTO();

        order.setId(payment.getId());
        order.setPaymentId(payment.getPaymentId());
        order.setOrderId(payment.getOrderId());
        order.setRideId(payment.getRideId());
        order.setCaptainId(payment.getCaptainId());
        order.setUserId(payment.getUserId());
        order.setTotalAmount(payment.getTotalAmount());
        order.setCaptainCommission(payment.getCaptainCommission());
        order.setPlatformCommission(payment.getPlatformCommission());
        order.setStatus(payment.getStatus().name());
        order.setIdempotencyKey(payment.getIdempotencyKey());

        return order;
    }
}
