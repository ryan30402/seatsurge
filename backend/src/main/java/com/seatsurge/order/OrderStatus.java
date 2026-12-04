package com.seatsurge.order;

/**
 * <pre>
 *            pay           (terminal)
 * PENDING ────────▶ CONFIRMED
 *    │
 *    ├── cancel ──▶ CANCELLED  (terminal)
 *    └── timeout ─▶ EXPIRED    (terminal)
 * </pre>
 * Every transition starts from PENDING and is applied with a row lock held, so two
 * competing transitions (a late payment racing the expiry reaper) cannot both win.
 */
public enum OrderStatus {
    PENDING,
    CONFIRMED,
    CANCELLED,
    EXPIRED
}
