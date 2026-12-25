package com.swiftride.paymentservice.Services;

import lombok.RequiredArgsConstructor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class KafkaProducerService {
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public KafkaProducerService(KafkaTemplate<String, Object> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    // waits for the broker to confirm, so a failed send is not lost silently
    public void sendMessage(String topic, Object message) {
        try {
            kafkaTemplate.send(topic, message).get(10, TimeUnit.SECONDS);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while sending " + topic, e);
        }
        catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("could not send " + topic, e);
        }
    }
}
