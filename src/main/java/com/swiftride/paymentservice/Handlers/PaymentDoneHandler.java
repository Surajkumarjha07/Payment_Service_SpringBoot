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

            // atomic, so of two simultaneous requests only one publishes the event
            if (paymentRepository.markSuccess(payment.getId(), message.getPaymentId()) == 0) {
                return;
            }

            // changed only after the update: doing it earlier makes JPA save it first, and the update then matches nothing
            payment.setPaymentId(message.getPaymentId());
            payment.setStatus(PaymentStatus.success);

            PaymentDoneDTO event = new PaymentDoneDTO();

            event.setFare(payment.getTotalAmount());
            event.setPaymentId(payment.getPaymentId());
            event.setOrderId(payment.getOrderId());
            event.setOrder(toOrderDTO(payment));
            event.setUserId(payment.getUserId());
            event.setRideId(payment.getRideId());
            event.setCaptainId(payment.getCaptainId());

            String jsonEvent =
                    objectMapper.writeValueAsString(event);

            try {
                kafkaProducerService.sendMessage("payment-settled", jsonEvent);
            }
            catch (Exception e) {
                // back to pending, so the same request can be retried
                paymentRepository.markPending(payment.getId());
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "could not settle the payment, try again!", e);
            }
        }
        catch (ResponseStatusException e) {
            throw e;
        }
        catch (Exception e) {
            throw new RuntimeException("Something went wrong while handling payment-done handler!" + e.getMessage(), e);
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
