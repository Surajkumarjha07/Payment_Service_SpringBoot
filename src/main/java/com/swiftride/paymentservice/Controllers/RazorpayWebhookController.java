package com.swiftride.paymentservice.Controllers;

import com.razorpay.RazorpayException;
import com.razorpay.Utils;
import com.swiftride.paymentservice.Entities.Payment;
import com.swiftride.paymentservice.Enums.PaymentStatus;
import com.swiftride.paymentservice.Handlers.PaymentDoneHandler;
import com.swiftride.paymentservice.Repositories.PaymentRepository;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

// Razorpay calls this itself, so a payment is recorded even if the user's browser never reports it
@RestController
public class RazorpayWebhookController {
    private final PaymentRepository paymentRepository;
    private final PaymentDoneHandler paymentDoneHandler;
    private final String webhookSecret;

    public RazorpayWebhookController(
            PaymentRepository paymentRepository,
            PaymentDoneHandler paymentDoneHandler,
            @Value("${razorpay.webhook.secret}") String webhookSecret
    ) {
        this.paymentRepository = paymentRepository;
        this.paymentDoneHandler = paymentDoneHandler;
        this.webhookSecret = webhookSecret;
    }

    // any status other than 2xx makes Razorpay send the event again later
    @PostMapping("/webhooks/razorpay")
    public ResponseEntity<Void> handle(
            @RequestBody byte[] body,
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature
    ) throws Exception {
        if (webhookSecret.isBlank()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }

        // the signature covers the exact bytes Razorpay sent
        String json = new String(body, StandardCharsets.UTF_8);

        if (signature == null || !isSignatureValid(json, signature)) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }

        JSONObject event = new JSONObject(json);

        if (!"payment.captured".equals(event.optString("event"))) {
            return ResponseEntity.ok().build();
        }

        JSONObject entity = event.getJSONObject("payload").getJSONObject("payment").getJSONObject("entity");
        Optional<Payment> existing = paymentRepository.findByOrderId(entity.optString("order_id"));

        // not one of ours, or already recorded by the browser
        if (existing.isEmpty() || existing.get().getStatus() == PaymentStatus.success) {
            return ResponseEntity.ok().build();
        }

        Payment payment = existing.get();

        if (entity.getLong("amount") != Math.round(payment.getTotalAmount() * 100)) {
            System.out.println("Webhook amount does not match order " + payment.getOrderId());
            return ResponseEntity.ok().build();
        }

        paymentDoneHandler.settle(payment, entity.getString("id"));

        return ResponseEntity.ok().build();
    }

    private boolean isSignatureValid(String json, String signature) {
        try {
            return Utils.verifyWebhookSignature(json, signature, webhookSecret);
        }
        catch (RazorpayException e) {
            return false;
        }
    }
}
