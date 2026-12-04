# 5. Server-Sent Events for the live seat map

**Status:** accepted

## Context

A buyer looking at a seat map should see seats disappear as others take them. The updates
flow one way, from server to browser. Buyers act through ordinary HTTP requests.

## Decision

Push seat changes over Server-Sent Events. Each instance keeps its own set of open
connections; Redis pub/sub carries every change to every instance.

## Alternatives considered

- **Polling.** Simple, but either slow to update or expensive: thousands of clients
  refetching a multi-kilobyte map every second during exactly the moments the system is busiest.
- **WebSocket.** Bidirectional, which is not needed here, and brings its own protocol,
  heartbeat and reconnection handling. SSE is plain HTTP: it passes through proxies and
  load balancers unchanged, and the browser reconnects by itself.

## Consequences

- The seat-map stream is public and unauthenticated, because `EventSource` cannot send an
  `Authorization` header and availability is not secret.
- Updates are best effort. A browser that was disconnected refetches the map when its
  stream reopens, and a periodic refetch repairs anything missed.
- Each open stream holds a connection on one instance. Proxies must not buffer the
  response (configured in `nginx.conf.template` and the ingress).
- With HTTP/1.1 a browser allows about six connections per origin, so many tabs on the
  same event would compete. Serving over HTTP/2 removes that limit.
