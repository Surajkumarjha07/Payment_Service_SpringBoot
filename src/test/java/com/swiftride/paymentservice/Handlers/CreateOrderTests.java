package com.swiftride.paymentservice.Handlers;

import com.sun.net.httpserver.HttpServer;
import com.swiftride.paymentservice.Controllers.paymentController;
import com.swiftride.paymentservice.DTOs.PaymentResponse;
import com.swiftride.paymentservice.Services.PaymentService;
import com.swiftride.paymentservice.Services.RideService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CreateOrderTests {
    private final PaymentService payments = mock(PaymentService.class);
    private HttpServer rides;
    private int rideStatus = 200;
    private MockMvc mvc;

    @BeforeEach
    void start() throws Exception {
        rides = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        rides.createContext("/internal/rides/payment-details", exchange -> {
            byte[] body = "{\"fare\":500,\"captainId\":\"real-captain\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(rideStatus, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        rides.start();
        RideService rideService = new RideService("http://127.0.0.1:" + rides.getAddress().getPort());
        mvc = MockMvcBuilders.standaloneSetup(new paymentController(payments, mock(PaymentDoneHandler.class), rideService)).build();
        when(payments.createOrder(any(), any(), any(), any(), any(), any())).thenReturn(new PaymentResponse());
    }

    @AfterEach
    void stop() {
        rides.stop(0);
    }

    private org.springframework.test.web.servlet.ResultActions createOrder() throws Exception {
        return mvc.perform(post("/orders/create-order")
                .header("x-user-payload", "{\"userId\":\"user-1\"}")
                .contentType("application/json")
                .content("{\"rideId\":\"ride-1\",\"fare\":\"1\",\"captainId\":\"forged\",\"provider\":\"razorpay\"}"));
    }

    @Test
    void chargesTheStoredFareNotTheOneSent() throws Exception {
        createOrder().andExpect(status().isCreated());
        verify(payments).createOrder("user-1", 500.0, "ride-1", "real-captain", "razorpay", null);
    }

    @Test
    void createsNoOrderWhenTheRideIsRefused() throws Exception {
        rideStatus = 404;
        createOrder().andExpect(status().isNotFound());
        verifyNoInteractions(payments);
    }

    @Test
    void createsNoOrderWhenRideServiceIsDown() throws Exception {
        rides.stop(0);
        createOrder().andExpect(status().isServiceUnavailable());
        verifyNoInteractions(payments);
    }
}
