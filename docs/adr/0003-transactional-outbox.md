# 3. Publish events through a transactional outbox

**Status:** accepted

## Context

When an order is confirmed, other parts of the system need to know (notifications, sales
statistics). The order lives in PostgreSQL, the events travel through Kafka, and there is
no transaction that spans both.

## Decision

Write each event as a row in `outbox_events` in the same database transaction as the state
change. A relay (`OutboxRelay`) polls for unpublished rows, sends them to Kafka keyed by
order id, and marks them published once Kafka acknowledges. Consumers record the ids of
messages they have processed and skip repeats.

## Alternatives considered

- **Commit, then publish.** A crash between the two loses the event for good. Nobody is
  notified and the statistics are silently wrong.
- **Publish, then commit.** A rollback after publishing announces a sale that never happened.
- **Kafka transactions.** They make Kafka writes atomic with each other, not with PostgreSQL.
- **Two-phase commit (XA).** Couples availability of the checkout to Kafka and is poorly
  supported operationally.
- **Change data capture (Debezium).** Reads the same outbox table from the write-ahead log
  instead of polling. Lower latency and no polling load, at the cost of running Kafka
  Connect. This is the planned upgrade; the table and the message contract do not change.

## Consequences

- An event exists if and only if its state change committed.
- Delivery is at least once, so every consumer must be idempotent. That is enforced with a
  `processed_messages` table written in the consumer's own transaction.
- One relay publishes at a time (PostgreSQL advisory lock), preserving write order at the
  cost of bounded throughput.
- Kafka being down does not affect purchases. The backlog is visible as a metric
  (`seatsurge.outbox.pending`).
