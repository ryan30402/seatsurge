# 1. One deployable, organised by feature

**Status:** accepted

## Context

The core operation, holding seats, changes seats, creates an order and records an event.
Those three writes must succeed or fail together. The team is small and the system is new.

## Decision

Build a single Spring Boot application (a modular monolith). Code is packaged by feature
(`order`, `payment`, `inventory`, `catalog`, ...). Features talk to each other through a
small number of service methods, and asynchronous work goes through Kafka even though the
consumers currently live in the same process.

## Alternatives considered

- **Microservices (inventory, order, payment, notification).** Each would own its data,
  so a hold would become a saga across services with compensation logic for partial
  failure. That is a large amount of machinery to rebuild what one database transaction
  already gives us, plus network hops on the hottest path. It buys independent scaling and
  deployment, which this system does not need yet.

## Consequences

- The purchase path is one local ACID transaction. The oversell guarantee is easy to state
  and test.
- One thing to build, deploy, observe and debug.
- All features scale together. The API is stateless, so this is horizontal scaling of one
  unit, limited by database connections.
- The seams for a later split already exist: consumers only depend on the `OrderEvent`
  message contract, so `messaging/` can move to its own deployable without touching checkout.
