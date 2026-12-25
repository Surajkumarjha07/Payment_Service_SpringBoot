package com.swiftride.paymentservice.Controllers;

import com.swiftride.paymentservice.DTOs.CreateOrderDTO;
import com.swiftride.paymentservice.DTOs.PaymentDoneDTO;
import com.swiftride.paymentservice.Handlers.PaymentDoneHandler;
import com.swiftride.paymentservice.DTOs.PaymentResponse;
import com.swiftride.paymentservice.Services.PaymentService;
import org.json.JSONObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/orders")
public class paymentController {
    private final PaymentService paymentService;

    private final PaymentDoneHandler paymentDoneHandler;

    public paymentController(PaymentService paymentService, PaymentDoneHandler paymentDoneHandler) {
        this.paymentService = paymentService;
        this.paymentDoneHandler = paymentDoneHandler;
    }

    @PostMapping("/create-order")
    public ResponseEntity<?> createOrder (
            @RequestBody CreateOrderDTO request,
            @RequestHeader(value = "x-user-payload", required = false) String userPayload
    ) {
        JSONObject payload = new JSONObject(userPayload);

        System.out.println("PAYLOAD ::::::::::::::: " + payload);

        if (
            request.getCaptainId() == null ||
            request.getRideId() == null ||
            request.getFare() == null
        ) {
            return ResponseEntity.badRequest().body(
                    Map.of(
                            "message", "credentials missing!",
                            "captainId", request.getCaptainId()
                    )
            );
        }

        try {
            PaymentResponse response = paymentService.createOrder(payload.getString("userId"), Double.parseDouble(request.getFare()), request.getRideId(), request.getCaptainId(), request.getProvider(), request.getIdempotencyKey());

            if (response == null) {
                return ResponseEntity
                        .status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body("Failed to create the order!");
            }

            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        }
        catch (Exception e) {
            throw new RuntimeException("Error in create-order controller: " + e.getMessage(), e);
        }
    }


    @PostMapping("/verify")
    public ResponseEntity<?> verifyPayment (
            @RequestBody PaymentDoneDTO request,
            @RequestHeader("x-user-payload") String userPayload
    ) {
        // the user comes from the gateway's verified token, never from the request body
        request.setUserId(new JSONObject(userPayload).getString("userId"));

        try {
            paymentDoneHandler.handle(request);
        }
        catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", String.valueOf(e.getReason())));
        }

        return ResponseEntity.ok(Map.of("message", "payment verified!"));
    }
}
