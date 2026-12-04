package com.seatsurge.payment;

import java.time.Instant;
import java.util.UUID;

public record Payment(UUID id, UUID orderId, PaymentStatus status, int amountCents, Instant createdAt,
        Instant updatedAt) {
}
