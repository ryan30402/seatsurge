package com.seatsurge.payment;

public enum PaymentStatus {
    /** Created, waiting for the provider to report an outcome. */
    INITIATED,
    SUCCEEDED,
    FAILED,
    /** Money was captured but the order had already lost its seats; it has to be returned. */
    REFUND_PENDING
}
