package com.swiftride.paymentservice.DTOs;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class PaymentDoneDTO {
    private Double fare;

    @JsonProperty("payment_id")
    private String paymentId;

    // read from the incoming message only, never published in outgoing events
    @JsonProperty(value = "razorpay_signature", access = JsonProperty.Access.WRITE_ONLY)
    private String razorpaySignature;

    private String orderId;
    private OrderDTO order;
    private String userId;
    private String rideId;
    private String captainId;
}
