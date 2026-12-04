package com.seatsurge.order;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The message published for every order state change. This record <em>is</em> the
 * contract with downstream consumers, so it is additive-only: new fields may appear,
 * existing ones never change meaning. Consumers ignore fields they do not know.
 *
 * @param messageId unique per event; consumers de-duplicate on it
 * @param type      one of the {@code TYPE_*} constants
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderEvent(
        UUID messageId,
        String type,
        UUID orderId,
        UUID userId,
        UUID eventId,
        List<Long> seatIds,
        int totalCents,
        Instant occurredAt) {

    public static final String TYPE_PLACED = "OrderPlaced";
    public static final String TYPE_CONFIRMED = "OrderConfirmed";
    public static final String TYPE_CANCELLED = "OrderCancelled";
    public static final String TYPE_EXPIRED = "OrderExpired";
    /** Payment arrived after the seats had been released; the money must go back. */
    public static final String TYPE_REFUND_REQUESTED = "OrderRefundRequested";
}
