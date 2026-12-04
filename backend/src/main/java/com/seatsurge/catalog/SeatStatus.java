package com.seatsurge.catalog;

public enum SeatStatus {
    AVAILABLE,
    /** Reserved by an unpaid order; returns to AVAILABLE if the order expires or is cancelled. */
    HELD,
    SOLD
}
