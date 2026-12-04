# Architecture

This document explains how SeatSurge works and why it is built this way. It is organised
around the questions a reviewer or an on-call engineer would ask.

## 1. The problem

A popular show goes on sale at 10:00:00. At 10:00:01 several thousand requests arrive for
the same few hundred seats. The system has to:

1. give each seat to **exactly one** buyer, whatever the interleaving;
2. tell everyone else "no" **quickly and cheaply**, because almost every request is a loser;
3. stay correct when a request is **retried**, a payment arrives **late**, or a dependency
   is **down**.

Requirement 1 is about correctness, requirement 2 about performance. The central design
decision is to solve them in two different places.

## 2. Shape of the system

One Spring Boot application, deployed as several identical stateless instances behind a
load balancer. Inside it, code is organised by feature (`order`, `payment`, `inventory`,
...), each with a narrow public surface. It is a modular monolith on purpose: the hard
part of this domain is a transaction that touches seats, orders and the outbox together,
and splitting those across services would trade a local transaction for a distributed one
with no benefit at this scale. [ADR 1](adr/0001-modular-monolith.md) has the full argument.

| Component | Owns | If it is lost |
|---|---|---|
| PostgreSQL | Every fact: users, events, seats, orders, payments, outbox | The service is down (readiness fails) |
| Redis | Speed: seat markers, rate-limit buckets, waiting room, cache, pub/sub | Slower, some features degrade; no data is wrong |
| Kafka | Decoupling: delivers order events to consumers | Purchases continue; notifications and stats lag |

## 3. Holding seats

```mermaid
sequenceDiagram
    participant B as Browser
    participant A as API
    participant R as Redis
    participant P as PostgreSQL
    B->>A: POST /events/{id}/holds<br/>Idempotency-Key: k
    A->>P: order for (user, k) exists?
    Note over A,P: yes → return it (a retry)
    A->>R: EVAL hold_seats.lua [seat keys] orderId ttl
    alt a seat is already marked
        R-->>A: conflict
        A-->>B: 409 SEAT_UNAVAILABLE
    else all marked atomically
        A->>P: BEGIN
        A->>P: SELECT … FOR UPDATE SKIP LOCKED
        Note over A,P: fewer rows than requested → ROLLBACK, release markers, 409
        A->>P: INSERT order · UPDATE seats · INSERT items · INSERT outbox
        A->>P: COMMIT
        A->>R: PUBLISH seat-updates
        A-->>B: 201 order, expires in 5 min
    end
```

### Layer 1: Redis says no, fast

`hold_seats.lua` checks that none of the requested seats is marked and then marks all of
them with a TTL. Redis runs a script without interleaving other commands, so check-then-set
is atomic without a distributed lock. Losers get their answer from memory and never open a
database transaction. The `seatsurge.holds` metric is tagged with where each attempt ended
(`success`, `rejected_redis`, `rejected_db`), so the dashboard shows this split live: while
Redis is healthy, `rejected_db` should stay close to zero.

### Layer 2: PostgreSQL decides

Redis can be flushed, fail over, or be unreachable. So the winner of layer 1 still has to
win in the database, and the database is sufficient on its own:

- `SELECT … WHERE status = 'AVAILABLE' ORDER BY id FOR UPDATE SKIP LOCKED` takes row locks
  on the seats. `SKIP LOCKED` means a competing transaction does not queue behind the lock;
  it sees fewer rows than it asked for and fails immediately. `ORDER BY id` gives every
  transaction the same lock order, which rules out deadlocks between overlapping requests.
- `UPDATE … WHERE status = 'AVAILABLE'` is a compare-and-set.
- A `CHECK` constraint ties `status` to `order_id`; a partial unique index allows one unpaid
  order per buyer per event; a unique constraint on `(user_id, idempotency_key)` makes
  duplicate requests collide.

`HoldConcurrencyTest` proves this layer in isolation by deleting the Redis markers
continuously while 40 threads race for one seat.

Redis calls sit **outside** the database transaction (the code uses `TransactionTemplate`
to make the boundary explicit), so a slow Redis never holds a database connection.

### Idempotency

The client generates an `Idempotency-Key` per purchase attempt and re-sends it on retry.
The server looks the key up first, and the unique constraint catches the case where two
copies of the request race. The frontend keeps the same key when a request may not have
arrived (network error, 5xx) and rotates it only after a definite answer.

A duplicate that arrives while the original is still committing is answered with 409;
retrying it returns the original order. This matches how payment APIs treat in-flight
duplicates.

## 4. Order lifecycle

```mermaid
stateDiagram-v2
    [*] --> PENDING: seats held
    PENDING --> CONFIRMED: payment succeeded
    PENDING --> CANCELLED: buyer cancelled
    PENDING --> EXPIRED: 5 minutes passed
    CONFIRMED --> [*]
    CANCELLED --> [*]
    EXPIRED --> [*]
```

Every transition starts from `PENDING` and is applied while holding the order's row lock,
with `WHERE status = 'PENDING'` in the update. Two transitions cannot both succeed.

**Expiry.** `OrderExpiryJob` runs on every instance every few seconds. It claims a batch
with `FOR UPDATE SKIP LOCKED`, so instances take disjoint batches with no coordination and
an order being confirmed right now is skipped rather than waited on.

**Payment vs. the clock.** The awkward case is a payment that lands around the deadline.
The webhook handler locks the order first:

- still `PENDING` → the seats are still held for it (the reaper cannot have released them
  without that same lock), so the buyer gets them, even if the timer has technically run out;
- already `EXPIRED` → the seats may belong to someone else, so the payment is marked
  `REFUND_PENDING` and an `OrderRefundRequested` event is emitted.

Both paths lock the order row before the payment row, so they queue instead of deadlocking.

## 5. Payments and webhooks

The webhook endpoint is public; its signature is the only proof of origin.

- **Authenticity**: `X-Signature: t=<unix>,v1=<hex>` where `v1 = HMAC-SHA256(secret, t + "." + rawBody)`.
  The HMAC covers the raw bytes (not re-serialised JSON) and is compared in constant time.
- **Replay**: the timestamp is signed and must be within five minutes.
- **Duplicates**: the provider's event id is a primary key; `INSERT … ON CONFLICT DO NOTHING`
  turns redelivery into a no-op acknowledged with 200.

The payment provider is mocked (`MockGatewayController`). It builds, signs and delivers an
event through the same handler a real provider would call, so all of the above is exercised
for real. Replacing it means deleting that class.

## 6. Events: the transactional outbox

Publishing to Kafka after the commit can lose the event (crash in between); publishing
before can announce something that then rolls back. So the event is written as a row in
`outbox_events` **in the same transaction** as the state change, and `OutboxRelay` publishes
rows afterwards.

- Delivery is **at least once**: a batch is marked published only after Kafka acknowledged
  it, so a crash re-sends it.
- Consumers are **idempotent**: each claims the message id in `processed_messages` in the
  same transaction as its side effect.
- Together that is exactly-once *effect* without a distributed transaction.
- A transaction-scoped PostgreSQL advisory lock makes one instance publish at a time, which
  keeps events in write order. Records are keyed by order id, so one order's events stay on
  one partition.
- A consumer that keeps failing a record retries three times, then parks it on a
  dead-letter topic so the partition keeps moving.

Two consumer groups read the topic independently: notifications and sales statistics.
Neither can slow down or fail a purchase.

## 7. Live seat map

Each browser holds one Server-Sent Events connection to one instance, but a seat can change
on any instance. After its transaction commits, the instance that changed a seat publishes
to a Redis channel; every instance is subscribed and forwards to its own connected browsers.

The map a browser shows is **eventually consistent**: a snapshot (cached for one second
under load) plus a stream of changes, reconciled by a periodic refetch. That is acceptable
because the map is advisory. Correctness is enforced when a hold is attempted, and a stale
map costs the buyer a "just taken" message, never a double sale.

## 8. Protecting the system from its users

- **Rate limiting**: token bucket in Redis (`token_bucket.lua`), per account when signed in
  and per IP otherwise, on the hold and authentication endpoints. Uses the Redis server
  clock so instances agree.
- **Waiting room**: for flagged events, buyers join a sorted set scored by a server-side
  sequence. A scheduler admits a fixed number per tick. This caps the load the purchase
  path sees at a rate we choose and makes the wait fair and visible.
- **Fail fast**: the connection pool times out in 3 s rather than queueing requests for 30.

All three fail **open** if Redis is unavailable. That is a deliberate trade: without Redis
the database constraints still guarantee correctness, and refusing every buyer because a
cache is down would turn a degradation into an outage.

## 9. When things fail

| Failure | Effect | Why it is safe |
|---|---|---|
| Redis unavailable | Holds go straight to the database; rate limiting and the waiting room stop limiting; caches read through; live updates reach only the local instance's browsers | PostgreSQL owns correctness; metric `seatsurge.redis.fallback` shows it happening |
| Redis loses its data | Same as above for a moment; markers are rebuilt by new holds | Sold and held seats are rejected by the database |
| Kafka unavailable | Purchases continue; outbox rows accumulate (`seatsurge.outbox.pending` rises); notifications and stats lag | Events are durable in PostgreSQL and published when Kafka returns |
| Instance dies mid-request | The database transaction rolls back; Redis markers expire by TTL | No partial state is ever committed |
| Instance dies after commit, before updating Redis | A marker is stale until its TTL: a free seat looks taken for up to six minutes | Wrong in the safe direction; self-healing |
| Webhook duplicated / forged / late | Applied once / rejected 401 / flagged for refund | Section 5 |
| Client retries a hold | Original order returned | Section 3 |
| PostgreSQL unavailable | Readiness fails, traffic is withdrawn, requests fail fast | Nothing can be sold without the source of truth, by design |

## 10. Security

- Stateless JWT (HS256) access tokens issued and verified with Spring Security's Nimbus
  support; issuer and expiry are validated. No server-side session, so no CSRF surface and
  any instance can serve any request.
- Passwords are hashed with bcrypt through a delegating encoder (the algorithm can be
  upgraded without a migration). Login takes the same time for unknown and known accounts.
- Authorisation is enforced in the API on every request; route guards in the frontend are
  a convenience only. Other users' orders return 404, not 403, so ids cannot be probed.
- Public GET routes are listed one by one in `SecurityConfig`; a new route is private by default.
- Request ids from clients are validated before they reach the logs.

**Trade-off to know about:** the browser keeps the token in `localStorage`, which a
cross-site-scripting bug could read. The mitigations are a short token lifetime and no
third-party scripts. A production deployment would move to an `httpOnly` cookie with CSRF
protection, or a backend-for-frontend, and add refresh tokens with rotation.

## 11. Operations

- **Probes**: liveness and readiness are separate. Readiness includes the database and
  deliberately excludes Redis (see section 9).
- **Rolling deploys**: graceful shutdown drains in-flight requests; the Kubernetes manifests
  set `maxUnavailable: 0`, a `preStop` pause, a PodDisruptionBudget and an autoscaler that
  scales up immediately and down slowly.
- **Metrics that matter** (dashboard in `deploy/observability`): hold outcomes and latency,
  orders settled, outbox backlog, connection-pool saturation, live connections, fallbacks.
- **Logs**: JSON in production, every line tagged with a request id that is also returned
  in the `X-Request-Id` response header.
- **Schema**: Flyway migrations only; Hibernate never alters tables.

## 12. Scaling

The API is stateless, so it scales horizontally until PostgreSQL connections run out;
`DB_POOL_SIZE × replicas` must stay under the database's limit (the manifests note this).
Beyond that, in order: a connection pooler (PgBouncer), read replicas for catalogue reads,
and partitioning `seats` by event. Redis seat keys carry a hash tag per event so the Lua
scripts remain valid on Redis Cluster.

## 13. Known limitations

These are the honest edges of the current implementation.

- The outbox relay is a single-publisher poller. It is simple and ordered, but its
  throughput is bounded; change-data-capture (Debezium) is the next step.
- No refresh tokens or token revocation; a token is valid until it expires.
- Refunds are flagged (`REFUND_PENDING`) and announced as an event, not executed.
- A waiting-room admission is time-boxed but not consumed by a purchase.
- The hold countdown in the browser uses the client's clock; the server's decision is
  authoritative, and the page polls for it at the deadline.
- No distributed tracing yet. Request ids correlate logs within the service; OpenTelemetry
  is the natural addition.
- Organizer accounts come from demo seeding; there is no role-management UI.
- Single region, single Redis node, single Kafka broker in the provided configurations.
