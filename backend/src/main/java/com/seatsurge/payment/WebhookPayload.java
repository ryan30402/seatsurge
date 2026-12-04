package com.seatsurge.payment;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * What the payment provider posts to us.
 *
 * @param id   the provider's id for this event; redelivery of the same event reuses it
 * @param type {@link #TYPE_SUCCEEDED} or {@link #TYPE_FAILED}
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WebhookPayload(String id, String type, UUID paymentId, Instant occurredAt) {

    public static final String TYPE_SUCCEEDED = "payment.succeeded";
    public static final String TYPE_FAILED = "payment.failed";
}
