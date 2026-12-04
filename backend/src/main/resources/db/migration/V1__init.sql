-- SeatSurge schema, v1.
-- PostgreSQL is the source of truth for seat ownership. Every invariant that matters
-- (no double-sell, one live reservation per buyer, idempotent requests) is enforced
-- here with constraints, so it still holds if Redis or the application misbehaves.

CREATE TABLE users (
    id            UUID PRIMARY KEY,
    email         VARCHAR(320) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    display_name  VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL CHECK (role IN ('USER', 'ORGANIZER', 'ADMIN')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- Case-insensitive uniqueness without requiring the citext extension.
CREATE UNIQUE INDEX users_email_uq ON users (lower(email));

CREATE TABLE events (
    id                    UUID PRIMARY KEY,
    organizer_id          UUID         NOT NULL REFERENCES users (id),
    title                 VARCHAR(200) NOT NULL,
    description           TEXT         NOT NULL DEFAULT '',
    venue                 VARCHAR(200) NOT NULL,
    starts_at             TIMESTAMPTZ  NOT NULL,
    sales_start_at        TIMESTAMPTZ  NOT NULL,
    status                VARCHAR(20)  NOT NULL CHECK (status IN ('DRAFT', 'ON_SALE', 'CLOSED')),
    waiting_room_enabled  BOOLEAN      NOT NULL DEFAULT FALSE,
    max_tickets_per_order INT          NOT NULL DEFAULT 4 CHECK (max_tickets_per_order BETWEEN 1 AND 10),
    version               BIGINT       NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX events_status_starts_idx ON events (status, starts_at);

CREATE TABLE orders (
    id              UUID PRIMARY KEY,
    user_id         UUID        NOT NULL REFERENCES users (id),
    event_id        UUID        NOT NULL REFERENCES events (id),
    status          VARCHAR(12) NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'CANCELLED', 'EXPIRED')),
    total_cents     INT         NOT NULL CHECK (total_cents >= 0),
    idempotency_key VARCHAR(80) NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    confirmed_at    TIMESTAMPTZ,
    -- A retried request with the same key must map to the same order.
    CONSTRAINT orders_idempotency_uq UNIQUE (user_id, idempotency_key)
);
-- A buyer may hold seats for an event in at most one unpaid order at a time.
-- Stops a single account from parking seats across many carts.
CREATE UNIQUE INDEX orders_one_pending_per_user_event_uq
    ON orders (user_id, event_id) WHERE status = 'PENDING';
-- The expiry reaper only ever scans unpaid orders; a partial index keeps that scan tiny.
CREATE INDEX orders_pending_expiry_idx ON orders (expires_at) WHERE status = 'PENDING';
CREATE INDEX orders_user_created_idx ON orders (user_id, created_at DESC);

CREATE TABLE seats (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id    UUID        NOT NULL REFERENCES events (id) ON DELETE CASCADE,
    section     VARCHAR(40) NOT NULL,
    row_label   VARCHAR(10) NOT NULL,
    seat_number INT         NOT NULL,
    price_cents INT         NOT NULL CHECK (price_cents >= 0),
    status      VARCHAR(12) NOT NULL DEFAULT 'AVAILABLE' CHECK (status IN ('AVAILABLE', 'HELD', 'SOLD')),
    order_id    UUID REFERENCES orders (id),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT seats_position_uq UNIQUE (event_id, section, row_label, seat_number),
    -- A seat is owned by an order exactly when it is not available.
    CONSTRAINT seats_owner_matches_status CHECK ((status = 'AVAILABLE') = (order_id IS NULL))
);
CREATE INDEX seats_order_idx ON seats (order_id) WHERE order_id IS NOT NULL;

-- Snapshot of what was reserved. Kept after the seats are released so an expired
-- order still shows what the buyer tried to purchase and at what price.
CREATE TABLE order_items (
    order_id    UUID        NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    seat_id     BIGINT      NOT NULL REFERENCES seats (id),
    section     VARCHAR(40) NOT NULL,
    row_label   VARCHAR(10) NOT NULL,
    seat_number INT         NOT NULL,
    price_cents INT         NOT NULL,
    PRIMARY KEY (order_id, seat_id)
);

CREATE TABLE payments (
    id           UUID PRIMARY KEY,
    order_id     UUID        NOT NULL REFERENCES orders (id),
    status       VARCHAR(20) NOT NULL CHECK (status IN ('INITIATED', 'SUCCEEDED', 'FAILED', 'REFUND_PENDING')),
    amount_cents INT         NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX payments_order_idx ON payments (order_id);

-- Payment providers deliver webhooks at least once. The primary key makes the
-- second delivery of the same provider event a no-op.
CREATE TABLE payment_webhook_events (
    provider_event_id VARCHAR(100) PRIMARY KEY,
    payment_id        UUID        NOT NULL REFERENCES payments (id),
    event_type        VARCHAR(40) NOT NULL,
    received_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Transactional outbox: domain events are written in the same transaction as the
-- state change and relayed to Kafka afterwards, so the two can never disagree.
CREATE TABLE outbox_events (
    id             UUID PRIMARY KEY,
    aggregate_type VARCHAR(40) NOT NULL,
    aggregate_id   VARCHAR(64) NOT NULL,
    event_type     VARCHAR(60) NOT NULL,
    payload        JSONB       NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at   TIMESTAMPTZ
);
CREATE INDEX outbox_unpublished_idx ON outbox_events (created_at, id) WHERE published_at IS NULL;

-- Consumer-side dedupe table: the relay is at-least-once, consumers must be idempotent.
CREATE TABLE processed_messages (
    consumer_group VARCHAR(60) NOT NULL,
    message_id     UUID        NOT NULL,
    processed_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer_group, message_id)
);

CREATE TABLE notifications (
    id         UUID PRIMARY KEY,
    user_id    UUID        NOT NULL REFERENCES users (id),
    order_id   UUID        NOT NULL REFERENCES orders (id),
    kind       VARCHAR(40) NOT NULL,
    message    TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX notifications_user_idx ON notifications (user_id, created_at DESC);

-- Read model maintained by a Kafka consumer; never written on the purchase path.
CREATE TABLE event_sales_stats (
    event_id      UUID PRIMARY KEY REFERENCES events (id) ON DELETE CASCADE,
    tickets_sold  INT         NOT NULL DEFAULT 0,
    revenue_cents BIGINT      NOT NULL DEFAULT 0,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
