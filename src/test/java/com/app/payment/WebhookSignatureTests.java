package com.app.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WebhookSignatureTests {

    private static final byte[] BODY = "{\"eventId\":\"e1\",\"type\":\"payment.succeeded\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void acceptsOnlyTheSignatureMadeWithTheSecret() {
        String good = WebhookSignature.sign("s3cret", BODY);
        assertThat(WebhookSignature.valid("s3cret", BODY, good)).isTrue();
        assertThat(WebhookSignature.valid("s3cret", BODY, good.toUpperCase())).isTrue();
        assertThat(WebhookSignature.valid("other", BODY, good)).isFalse();
        assertThat(WebhookSignature.valid("s3cret", "{}".getBytes(StandardCharsets.UTF_8), good)).isFalse();
    }

    @Test
    void missingSecretOrSignatureIsNeverValid() {
        assertThat(WebhookSignature.valid("", BODY, "abc")).isFalse();
        assertThat(WebhookSignature.valid("s3cret", BODY, null)).isFalse();
        assertThat(WebhookSignature.valid("s3cret", BODY, " ")).isFalse();
    }
}
