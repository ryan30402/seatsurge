package com.seatsurge.messaging;

public final class Topics {

    /** Order lifecycle events, keyed by order id. */
    public static final String ORDERS = "seatsurge.orders";

    /** Where records land after a consumer has failed them repeatedly. Suffix is Spring Kafka's default. */
    public static final String ORDERS_DLT = ORDERS + "-dlt";

    private Topics() {
    }
}
