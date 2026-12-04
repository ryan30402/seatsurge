package com.seatsurge.inventory;

import java.util.List;
import java.util.UUID;

import com.seatsurge.catalog.SeatStatus;

/** A change to the seat map, pushed to every browser watching the event. */
public record SeatUpdate(UUID eventId, List<Long> seatIds, SeatStatus status) {
}
