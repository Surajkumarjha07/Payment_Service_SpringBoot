package com.swiftride.paymentservice.Handlers;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swiftride.paymentservice.Controllers.RazorpayWebhookController;
import com.swiftride.paymentservice.Entities.Payment;
import com.swiftride.paymentservice.Enums.PaymentStatus;
import com.swiftride.paymentservice.Repositories.PaymentRepository;
import com.swiftride.paymentservice.Services.KafkaProducerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RazorpayWebhookTests {
    private final PaymentRepository repository = mock(PaymentRepository.class);
    private final KafkaProducerService producer = mock(KafkaProducerService.class);
    private final Payment payment = new Payment();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        PaymentDoneHandler handler = new PaymentDoneHandler();
        ReflectionTestUtils.setField(handler, "paymentRepository", repository);
        ReflectionTestUtils.setField(handler, "kafkaProducerService", producer);
        ReflectionTestUtils.setField(handler, "objectMapper", new ObjectMapper());

        payment.setId(1L);
        payment.setOrderId("order_1");
        payment.setRideId("ride-1");
        payment.setTotalAmount(500.0);
        when(repository.findByOrderId("order_1")).thenReturn(Optional.of(payment));
        when(repository.markSuccess(1L, "pay_1")).thenReturn(1);

        mvc = MockMvcBuilders.standaloneSetup(new RazorpayWebhookController(repository, handler, "secret")).build();
    }

    private static String event(int amount) {
        return "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_1\",\"order_id\":\"order_1\",\"amount\":" + amount + "}}}}";
    }

    private ResultActions send(String body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));

        return mvc.perform(post("/webhooks/razorpay").header("X-Razorpay-Signature", signature)
                .contentType("application/json").content(body));
    }

    @Test
    void recordsAPaymentTheBrowserNeverReported() throws Exception {
        send(event(50000), "secret").andExpect(status().isOk());
        verify(repository).markSuccess(1L, "pay_1");
        verify(producer).sendMessage(eq("payment-settled"), anyString());
    }

    @Test
    void rejectsAForgedSignature() throws Exception {
        send(event(50000), "guess").andExpect(status().isBadRequest());
        verifyNoInteractions(repository, producer);
    }

    @Test
    void ignoresAWrongAmount() throws Exception {
        send(event(100), "secret").andExpect(status().isOk());
        verifyNoInteractions(producer);
    }

    @Test
    void doesNotSettleTwice() throws Exception {
        payment.setStatus(PaymentStatus.success);
        send(event(50000), "secret").andExpect(status().isOk());
        verifyNoInteractions(producer);
    }

    @Test
    void keepsTheEventQueuedWhenItCannotBeSent() throws Exception {
        doThrow(new RuntimeException("kafka down")).when(producer).sendMessage(anyString(), anyString());
        send(event(50000), "secret").andExpect(status().isOk());
        verify(repository, never()).markEventSent(1L);
    }
}
