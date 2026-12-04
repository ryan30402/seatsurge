package com.seatsurge.order;

import java.time.Instant;
import java.util.UUID;

/** An immutable snapshot of an order row. State changes go through {@link OrderRepository}. */
public record Order(
        UUID id,
        UUID userId,
        UUID eventId,
        OrderStatus status,
        int totalCents,
        String idempotencyKey,
        Instant expiresAt,
        Instant createdAt,
        Instant updatedAt,
        Instant confirmedAt) {

    public boolean isPending() {
        return status == OrderStatus.PENDING;
    }
}
