# SeatSurge

A ticketing platform built around one hard problem: **thousands of people want the same
seat in the same second, and exactly one of them may have it.**

Buyers pick seats on a live seat map, hold them for five minutes, and pay. Organizers
create events and watch sales. Underneath, the system is designed so that overselling is
impossible, retries are harmless, and losing Redis or Kafka degrades the service instead
of breaking it.

```mermaid
flowchart LR
    B["Browser<br/>React SPA"] -->|"/api"| N[nginx]
    N --> A["Spring Boot API<br/>stateless, N instances"]
    A -->|"1 · atomic hold (Lua)"| R[(Redis)]
    A -->|"2 · row locks + constraints"| P[(PostgreSQL)]
    P -->|"outbox relay"| K[[Kafka]]
    K --> C1[Notification consumer]
    K --> C2[Sales-stats consumer]
    R -. "pub/sub" .-> A
    A -. "SSE: live seat map" .-> B
    M[Prometheus + Grafana] -->|scrape| A
```

## What it does

| Area | Behaviour |
|---|---|
| **Seat holds** | All-or-nothing reservation of 1–N seats with a 5-minute expiry. Two independent layers: a Redis Lua script rejects the losers of a race in memory, PostgreSQL row locks decide the winner. |
| **Idempotency** | Every purchase attempt carries an `Idempotency-Key`. A retried request returns the original order instead of reserving twice. |
| **Payments** | Provider webhooks verified with HMAC-SHA256 over the raw body plus a signed timestamp. Duplicate deliveries are applied once; a payment that arrives after the seats were released is flagged for refund. |
| **Expiry** | A reaper returns abandoned carts to sale. It runs on every instance with no leader election (`FOR UPDATE SKIP LOCKED`). |
| **Events out** | Transactional outbox → Kafka. State change and event commit together; consumers de-duplicate, so each event takes effect exactly once. |
| **Live seat map** | Server-Sent Events, fanned out across instances with Redis pub/sub. |
| **Waiting room** | For high-demand events buyers queue in a Redis sorted set and are admitted at a fixed rate. |
| **Rate limiting** | Distributed token bucket (Redis Lua) per account or IP. |
| **Operations** | Health probes, Prometheus metrics, a Grafana dashboard, JSON logs with a request id, graceful shutdown. |

## Stack

| Layer | Technology |
|---|---|
| Backend | Java 21 (virtual threads, records), Spring Boot 4.1, Spring Security (JWT), Spring Data JPA + `JdbcClient`, Flyway |
| Data | PostgreSQL 17, Redis 7, Apache Kafka 3.9 (KRaft) |
| Frontend | React 19, TypeScript, Vite, TanStack Query, React Router |
| Tests | JUnit, AssertJ, MockMvc, Testcontainers, Awaitility · Vitest, Testing Library · k6 |
| Delivery | Docker (multi-stage, layered jar), Docker Compose, nginx, GitHub Actions, Kubernetes manifests |
| Observability | Spring Boot Actuator, Micrometer, Prometheus, Grafana |

## Run it

Requires Docker.

```bash
docker compose up --build
```

| | |
|---|---|
| App | <http://localhost:3000> |
| API docs (Swagger UI) | <http://localhost:8080/swagger-ui.html> |
| Grafana dashboard | <http://localhost:3001> |
| Prometheus | <http://localhost:9090> |

Two accounts and three events are created on first start:

| Role | Email | Password |
|---|---|---|
| Buyer | `buyer@seatsurge.dev` | `buyer12345` |
| Organizer | `organizer@seatsurge.dev` | `organizer123` |

Try this: open the same event in two browser windows, select a seat in one, hold it, and
watch it change in the other without a refresh. Then let the five-minute clock run out,
or pay with the test provider.

### Develop

```bash
make infra        # PostgreSQL, Redis, Kafka in Docker
make backend      # API on :8080 (Java 21, Maven)
make frontend     # UI on :5173 with hot reload, proxying /api to :8080
```

Or let the backend start its own containers, with nothing but Docker installed:

```bash
cd backend && mvn spring-boot:test-run
```

### Test

```bash
make test-backend     # unit + integration tests against real PostgreSQL/Redis/Kafka (Testcontainers)
make test-frontend    # ESLint, tsc, Vitest
```

The backend suite includes the tests this project exists for:

- `HoldConcurrencyTest`: 40 threads race for one seat and exactly one wins; the same holds
  while Redis markers are being deleted underneath them; overlapping multi-seat requests
  never split or share a seat.
- `IdempotencyTest`, `OrderExpiryTest`, `PaymentWebhookTest`: retries, timeouts, forged,
  duplicated and late webhooks.

### Load test

```bash
RATE_LIMIT_ENABLED=false docker compose up --build   # all k6 users share one IP
make loadtest                                        # 300 buyers rush 200 seats
make verify                                          # SQL proof that nothing was oversold
```

## Layout

```
backend/                  Spring Boot application
  src/main/java/com/seatsurge/
    auth/                 accounts, JWT, security configuration
    catalog/              events and seat inventory
    inventory/            Redis seat guard, live seat-map updates (SSE)
    order/                the purchase path: hold, confirm, cancel, expire
    payment/              payments, webhook verification, mock provider
    outbox/               transactional outbox and Kafka relay
    messaging/            Kafka consumers (notifications, sales stats)
    queue/                waiting room
    common/               errors, rate limiter, cache, shared infrastructure
  src/main/resources/
    db/migration/         Flyway SQL migrations
    redis/                Lua scripts
frontend/                 React single-page app
deploy/
  k8s/                    Kubernetes manifests (Kustomize)
  observability/          Prometheus config, Grafana dashboard
loadtest/                 k6 scenario and SQL invariant checks
docs/                     architecture, decisions, technology guide
```

## Read next

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): how a hold works end to end, the consistency
  model, what happens when each dependency fails, and known limitations.
- [docs/adr/](docs/adr): the main design decisions and the alternatives that were rejected.
