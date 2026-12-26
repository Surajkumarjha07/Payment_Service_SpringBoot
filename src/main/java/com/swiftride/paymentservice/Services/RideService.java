package com.swiftride.paymentservice.Services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@Service
public class RideService {
    private final RestClient restClient;

    public RideService(@Value("${ride-service.url}") String rideServiceUrl) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(3000);
        requestFactory.setReadTimeout(5000);

        this.restClient = RestClient.builder()
                .baseUrl(rideServiceUrl)
                .requestFactory(requestFactory)
                .build();
    }

    public record PaymentDetails(Double fare, String captainId) {}

    // the amount and the captain come from the stored ride, never from the browser
    public PaymentDetails getPaymentDetails(String rideId, String userId) {
        try {
            return restClient.post()
                    .uri("/internal/rides/payment-details")
                    .body(Map.of("rideId", rideId, "userId", userId))
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> {
                        throw new ResponseStatusException(response.getStatusCode(), "this ride cannot be paid for!");
                    })
                    .body(PaymentDetails.class);
        }
        catch (RestClientException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "ride service is unavailable, try again!", e);
        }
    }
}
