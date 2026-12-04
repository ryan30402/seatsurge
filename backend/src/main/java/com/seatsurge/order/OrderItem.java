package com.seatsurge.order;

import java.util.UUID;

public record OrderItem(UUID orderId, long seatId, String section, String rowLabel, int seatNumber, int priceCents) {
}
