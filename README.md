# SeatSurge

A ticketing platform built around one hard problem: **thousands of people want the same
seat in the same second, and exactly one of them may have it.**

Buyers pick seats on a live seat map, hold them for five minutes, and pay. Organizers
create events and watch sales. Underneath, the system is designed so that overselling is
impossible, retries are harmless, and losing Redis or Kafka degrades the service instead
of breaking it.

https://github.com/user-attachments/assets/5fd83435-333f-4b85-b3f4-c010048b3946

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
| **Ticket finder** | Pick a party size and get one listing per row with that many seats together, ordered by price or by closeness to the stage, with an optional price limit. Pointing at a listing shows its seats on the map. |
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
| Delivery | Docker (multi-stage, layered jar), Docker Compose, nginx, GitHub Actions, Kubernetes manifests; run on Google Compute Engine |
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

### Run it on a cloud VM

The same Compose file runs on a single VM. The project has been run this way on Google
Compute Engine: an `e2-standard-2` instance with no public address, Cloud NAT for outbound
downloads, and an IAP tunnel to reach the app.

```bash
# on the VM, with Docker installed
git clone https://github.com/ryan30402/seatsurge.git && cd seatsurge
printf 'JWT_SECRET=%s\nPAYMENT_WEBHOOK_SECRET=%s\n' "$(openssl rand -hex 32)" "$(openssl rand -hex 32)" > .env
sudo docker compose up -d --build

# on your machine: forward a local port to the app, then open http://localhost:3300
gcloud compute ssh INSTANCE --zone=ZONE --tunnel-through-iap -- -N -L 3300:localhost:3000
```

Compose reads the two secrets from `.env`; the values in `docker-compose.yml` are
development defaults. The demo accounts have published passwords, so keep the stack off
public addresses. The tunnel above does that.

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

Results from five consecutive runs on a MacBook (one backend instance, rate limiting off,
mock payments, k6 on the same machine). In each run, 1,000 buyers send 10,000 hold
requests for 500 seats. Run 1 started right after `docker compose up`, so the JVM was
still cold.

| Run | Median | p95 | Max | Unexpected responses | Oversold seats |
|---|---|---|---|---|---|
| 1 (cold start) | 55.7 ms | 462 ms | 1.36 s | 0 | 0 |
| 2 | 5.3 ms | 225 ms | 1.02 s | 0 | 0 |
| 3 | 3.1 ms | 168 ms | 0.50 s | 0 | 0 |
| 4 | 3.2 ms | 187 ms | 0.46 s | 0 | 0 |
| 5 | 2.5 ms | 189 ms | 1.04 s | 0 | 0 |

`make verify` reported zero violations on all 9 checks after these runs. The numbers are
timings for this scenario on a laptop, not a throughput benchmark. To run the same
scenario:

```bash
k6 run -e BUYERS=1000 -e ATTEMPTS=10 -e ROWS=20 -e SEATS_PER_ROW=25 loadtest/on-sale-rush.js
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
