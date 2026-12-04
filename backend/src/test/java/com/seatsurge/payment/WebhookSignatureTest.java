package com.seatsurge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

class WebhookSignatureTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final String BODY = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\"}";

    private final WebhookSignature signature = new WebhookSignature("test-secret", Duration.ofMinutes(5));

    @Test
    void acceptsAPayloadItSignedItself() {
        String header = signature.sign(BODY, NOW);

        assertThat(header).startsWith("t=" + NOW.getEpochSecond() + ",v1=");
        assertThat(signature.isValid(BODY, header, NOW)).isTrue();
    }

    @Test
    void rejectsABodyThatWasAlteredAfterSigning() {
        String header = signature.sign(BODY, NOW);

        assertThat(signature.isValid(BODY.replace("evt_1", "evt_2"), header, NOW)).isFalse();
    }

    @Test
    void rejectsASignatureMadeWithADifferentSecret() {
        String forged = new WebhookSignature("attacker-guess", Duration.ofMinutes(5)).sign(BODY, NOW);

        assertThat(signature.isValid(BODY, forged, NOW)).isFalse();
    }

    @Test
    void rejectsAReplayedRequestOutsideTheToleranceWindow() {
        String header = signature.sign(BODY, NOW);

        assertThat(signature.isValid(BODY, header, NOW.plus(Duration.ofMinutes(4)))).isTrue();
        assertThat(signature.isValid(BODY, header, NOW.plus(Duration.ofMinutes(6)))).isFalse();
    }

    @Test
    void rejectsATimestampThatWasChangedToLookFresh() {
        String header = signature.sign(BODY, NOW);
        Instant later = NOW.plus(Duration.ofHours(1));
        String refreshed = header.replace("t=" + NOW.getEpochSecond(), "t=" + later.getEpochSecond());

        // The timestamp is part of the signed data, so editing it invalidates the HMAC.
        assertThat(signature.isValid(BODY, refreshed, later)).isFalse();
    }

    @Test
    void rejectsMalformedHeaders() {
        assertThat(signature.isValid(BODY, null, NOW)).isFalse();
        assertThat(signature.isValid(BODY, "", NOW)).isFalse();
        assertThat(signature.isValid(BODY, "garbage", NOW)).isFalse();
        assertThat(signature.isValid(BODY, "t=abc,v1=00", NOW)).isFalse();
        assertThat(signature.isValid(BODY, "t=" + NOW.getEpochSecond() + ",v1=not-hex", NOW)).isFalse();
        assertThat(signature.isValid(BODY, "v1=00", NOW)).isFalse();
    }
}
