package com.swiftride.paymentservice.DTOs;

import lombok.Data;

@Data
public class CreateOrderDTO {
    private String rideId;
    private String provider;
    private String idempotencyKey;
}
