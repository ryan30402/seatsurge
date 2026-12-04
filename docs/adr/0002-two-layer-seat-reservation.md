# 2. Reserve seats in two layers: Redis in front, PostgreSQL as the authority

**Status:** accepted

## Context

During an on-sale almost every request loses. Correctness (one seat, one owner) and
throughput (rejecting thousands of losers per second) pull the design in different
directions.

## Decision

- **Redis** holds a short-lived marker per seat, set by an atomic Lua script that reserves
  all requested seats or none. It rejects contended requests in memory.
- **PostgreSQL** is the only place seat ownership changes. The winner of the Redis check
  must still take row locks (`FOR UPDATE SKIP LOCKED`) and pass the constraints.
- Redis is treated as an optimisation. If it is unreachable the request proceeds to the
  database.

## Alternatives considered

- **PostgreSQL only.** Correct and simplest. Under a spike every loser costs a connection
  and a transaction; the pool saturates and winners queue behind losers.
- **Redis only (as the source of truth).** Fast, but Redis replication is asynchronous: a
  failover can lose acknowledged writes, which here means selling a seat twice. Persisting
  orders would still need a database, and then the two stores have to be reconciled.
- **Pessimistic locking that waits** (`FOR UPDATE` without `SKIP LOCKED`). Losers queue on
  the row lock and hold connections while they wait, only to be told no.
- **Optimistic locking** (version column, retry on conflict). Fine for low contention; under
  a rush it turns into retry storms.
- **A distributed lock** (Redlock) around a read-modify-write. More round trips, and its
  safety depends on clocks and timeouts; a script that does the whole check-and-set
  atomically needs no lock at all.
- **A queue in front of inventory** (serialise all holds per event through one consumer).
  Strong ordering, but asynchronous: the buyer has to wait for or poll the result. Worth
  revisiting if a single event outgrows what one database can serialise.

## Consequences

- No interleaving of requests, and no Redis failure, can oversell a seat. Tests cover both
  (`HoldConcurrencyTest`).
- Two stores must be kept roughly in step. Markers are written before the transaction and
  cleaned up after it; if the process dies in between, the marker expires by TTL. The
  failure mode is a free seat briefly looking taken, never the reverse.
- The Redis marker's TTL is the hold time plus a grace period, so Redis never frees a seat
  before the database does.
