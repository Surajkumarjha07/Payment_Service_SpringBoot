package com.swiftride.paymentservice.Handlers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.swiftride.paymentservice.Controllers.paymentController;
import com.swiftride.paymentservice.DTOs.PaymentDoneDTO;
import com.swiftride.paymentservice.Entities.Payment;
import com.swiftride.paymentservice.Enums.PaymentStatus;
import com.swiftride.paymentservice.Repositories.PaymentRepository;
import com.swiftride.paymentservice.Services.KafkaProducerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PaymentDoneHandlerTests {
    private static final String SECRET = "test_secret";

    private final PaymentRepository repository = mock(PaymentRepository.class);
    private final KafkaProducerService producer = mock(KafkaProducerService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final PaymentDoneHandler handler = new PaymentDoneHandler();
    private final Payment payment = new Payment();

    @BeforeEach
    void setUp() {
        handler.paymentRepository = repository;
        handler.kafkaProducerService = producer;
        handler.objectMapper = mapper;
        handler.razorpayKeySecret = SECRET;

        payment.setId(1L);
        payment.setOrderId("order_1");
        payment.setRideId("ride_1");
        payment.setUserId("user_1");
        payment.setCaptainId("captain_1");
        payment.setTotalAmount(100.0);
        payment.setCaptainCommission(80.0);
        payment.setPlatformCommission(20.0);
        when(repository.findByRideId("ride_1")).thenReturn(Optional.of(payment));
        // JPA writes pending changes to the database before running the update, so the
        // payment must be untouched here or the update would match no row
        when(repository.markSuccess(1L, "pay_1")).thenAnswer(call -> {
            assertEquals(PaymentStatus.pending, payment.getStatus());
            assertNull(payment.getPaymentId());
            return 1;
        });
    }

    @Test
    void validSignatureSettlesPaymentUsingStoredCommission() throws Exception {
        handler.handle(message("user_1", "order_1", sign("order_1", "pay_1")));

        assertEquals(PaymentStatus.success, payment.getStatus());
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(producer).sendMessage(eq("payment-settled"), event.capture());
        verifyNoMoreInteractions(producer);

        JsonNode json = mapper.readTree((String) event.getValue());
        assertEquals(80.0, json.at("/order/captainCommission").asDouble());
        assertEquals("pay_1", json.get("payment_id").asText());
        assertFalse(json.has("razorpay_signature"));
    }

    @Test
    void forgedSignatureIsRejected() throws Exception {
        assertRejected(message("user_1", "order_1", "forged"), 400);
    }

    @Test
    void missingSignatureIsRejected() throws Exception {
        assertRejected(message("user_1", "order_1", null), 400);
    }

    @Test
    void signatureFromAnotherOrderIsRejected() throws Exception {
        assertRejected(message("user_1", "order_2", sign("order_2", "pay_1")), 400);
    }

    @Test
    void anotherUsersPaymentIsRejected() throws Exception {
        assertRejected(message("user_2", "order_1", sign("order_1", "pay_1")), 403);
    }

    @Test
    void losingASimultaneousRequestPublishesNothing() throws Exception {
        when(repository.markSuccess(1L, "pay_1")).thenReturn(0);
        handler.handle(message("user_1", "order_1", sign("order_1", "pay_1")));
        verifyNoInteractions(producer);
    }

    @Test
    void repeatedMessagePublishesOnlyOnce() throws Exception {
        PaymentDoneDTO message = message("user_1", "order_1", sign("order_1", "pay_1"));
        handler.handle(message);
        handler.handle(message);
        verify(producer, times(1)).sendMessage(eq("payment-settled"), any());
    }

    @Test
    void verifyEndpointTakesTheUserFromTheHeader() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new paymentController(null, handler, null)).build();
        // the body claims to be user_1, which must be ignored
        String body = mapper.createObjectNode()
                .put("fare", "100")
                .put("payment_id", "pay_1")
                .put("razorpay_signature", sign("order_1", "pay_1"))
                .put("orderId", "order_1")
                .put("userId", "user_1")
                .put("rideId", "ride_1")
                .toString();

        mvc.perform(post("/orders/verify").contentType("application/json").content(body)
                .header("x-user-payload", "{\"userId\":\"user_2\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/orders/verify").contentType("application/json").content(body)
                .header("x-user-payload", "{\"userId\":\"user_1\"}")).andExpect(status().isOk());
    }

    @Test
    void failedSendKeepsTheEventQueued() throws Exception {
        doThrow(new IllegalStateException("broker down")).when(producer).sendMessage(any(), any());

        handler.handle(message("user_1", "order_1", sign("order_1", "pay_1")));

        assertFalse(payment.isEventSent());
        verify(repository, never()).markEventSent(any());
    }

    @Test
    void queuedEventsAreSentLater() throws Exception {
        payment.setStatus(PaymentStatus.success);
        payment.setPaymentId("pay_1");
        when(repository.findByStatusAndEventSentFalse(PaymentStatus.success)).thenReturn(List.of(payment));

        handler.resendUnsentEvents();

        verify(producer).sendMessage(eq("payment-settled"), any());
        verify(repository).markEventSent(1L);
    }

    private void assertRejected(PaymentDoneDTO message, int status) {
        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> handler.handle(message));
        assertEquals(status, error.getStatusCode().value());
        assertEquals(PaymentStatus.pending, payment.getStatus());
        verify(repository, never()).markSuccess(any(), any());
        verifyNoInteractions(producer);
    }

    // parsed from JSON, as the Kafka consumer does, with an inflated commission from the browser
    private PaymentDoneDTO message(String userId, String orderId, String signature) throws Exception {
        String json = mapper.createObjectNode()
                .put("fare", 100)
                .put("payment_id", "pay_1")
                .put("razorpay_signature", signature)
                .put("orderId", orderId)
                .put("userId", userId)
                .put("rideId", "ride_1")
                .put("captainId", "captain_1")
                .set("order", mapper.createObjectNode().put("captainCommission", 999999))
                .toString();
        return mapper.readValue(json, PaymentDoneDTO.class);
    }

    private static String sign(String orderId, String paymentId) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal((orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8)));
    }
}
