package com.app.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.TestcontainersConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.security.jwt.secret=test-secret-test-secret-test-secret-0123", "app.payments.webhook-secret=whsec_test", "app.payments.sandbox.enabled=true"})
@Import(TestcontainersConfig.class)
class PaymentWebhookTests {

    @Value("${local.server.port}") int port;
    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> post(String signature, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/payments/webhooks/CARD"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json));
        if (signature != null) b.header("X-Signature", signature);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aWebhookWithoutAValidSignatureIsRejectedAndNeverTouchesMoney() throws Exception {
        String json = "{\"eventId\":\"e1\",\"type\":\"payment.succeeded\",\"paymentId\":\"" + UUID.randomUUID() + "\"}";
        assertThat(post(null, json).statusCode()).isEqualTo(401);
        assertThat(post("deadbeef", json).statusCode()).isEqualTo(401);
    }

    @Test
    void aSignedWebhookForAnUnknownPaymentIsNotFoundAndAMalformedOneIsBad() throws Exception {
        String json = "{\"eventId\":\"e2\",\"type\":\"payment.succeeded\",\"paymentId\":\"" + UUID.randomUUID() + "\"}";
        assertThat(post(WebhookSignature.sign("whsec_test", json.getBytes(StandardCharsets.UTF_8)), json).statusCode()).isEqualTo(404);
        String bad = "{\"type\":\"payment.succeeded\"}";
        assertThat(post(WebhookSignature.sign("whsec_test", bad.getBytes(StandardCharsets.UTF_8)), bad).statusCode()).isEqualTo(400);
    }
}
