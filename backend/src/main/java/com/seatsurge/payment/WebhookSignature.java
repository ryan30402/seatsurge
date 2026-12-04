package com.seatsurge.payment;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs and verifies webhook payloads the way payment providers do it:
 * {@code X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256 of "t.body">}.
 *
 * <p>The webhook endpoint is public, so the signature is the only thing proving a
 * "payment succeeded" message came from the provider and not from someone who wants
 * free tickets. Three details carry the security:
 * <ul>
 *   <li>the HMAC covers the <em>raw</em> request bytes, not re-serialised JSON;</li>
 *   <li>the timestamp is signed too and must be recent, which blocks replaying an old
 *       captured request;</li>
 *   <li>the comparison is constant-time, so the response time leaks nothing about how
 *       many leading characters of a forged signature were right.</li>
 * </ul>
 * Plain Java on purpose: no framework types, trivially unit-testable.
 */
public final class WebhookSignature {

    public static final String HEADER = "X-Signature";
    private static final String ALGORITHM = "HmacSHA256";

    private final byte[] secret;
    private final Duration tolerance;

    public WebhookSignature(String secret, Duration tolerance) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("Webhook secret must not be blank");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.tolerance = tolerance;
    }

    /** Builds the header value for a payload sent at {@code timestamp}. */
    public String sign(String body, Instant timestamp) {
        long seconds = timestamp.getEpochSecond();
        return "t=" + seconds + ",v1=" + HexFormat.of().formatHex(hmac(seconds, body));
    }

    /** @return true only if the header is well-formed, fresh, and matches the body */
    public boolean isValid(String body, String header, Instant now) {
        if (body == null || header == null) {
            return false;
        }
        Long seconds = null;
        byte[] presented = null;
        for (String part : header.split(",")) {
            String[] pair = part.trim().split("=", 2);
            if (pair.length != 2) {
                return false;
            }
            try {
                if ("t".equals(pair[0])) {
                    seconds = Long.parseLong(pair[1]);
                } else if ("v1".equals(pair[0])) {
                    presented = HexFormat.of().parseHex(pair[1]);
                }
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        if (seconds == null || presented == null) {
            return false;
        }
        long ageSeconds = Math.abs(now.getEpochSecond() - seconds);
        if (ageSeconds > tolerance.toSeconds()) {
            return false;
        }
        return MessageDigest.isEqual(hmac(seconds, body), presented);
    }

    private byte[] hmac(long seconds, String body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            mac.update((seconds + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA256 is required on every Java runtime", e);
        }
    }
}
