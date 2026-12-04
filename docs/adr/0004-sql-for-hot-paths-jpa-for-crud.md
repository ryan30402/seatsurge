# 4. Hand-written SQL on contended paths, JPA for plain CRUD

**Status:** accepted

## Context

The application has two kinds of persistence work. Users and events are ordinary
aggregates: created, read, occasionally edited by one person. Seats, orders, payments and
the outbox are written under heavy contention, where the exact locking behaviour of each
statement is the design.

## Decision

- `User` and `Event` are JPA entities with Spring Data repositories. `Event` uses
  `@Version` for optimistic locking.
- Seats, orders, payments, the outbox and the read models use Spring's `JdbcClient` with
  explicit SQL and explicit row mappers.
- Both run on the same connection inside the same transaction manager.
- Flyway owns the schema; Hibernate is set to never create or alter tables.

## Why not one approach everywhere

- **JPA everywhere.** The statements that matter here (`FOR UPDATE SKIP LOCKED`,
  conditional bulk updates with `RETURNING`, `INSERT … ON CONFLICT`, advisory locks) are
  either native queries anyway or hidden behind flush ordering and dirty checking. On this
  path it must be obvious which rows are locked, in what order, and when.
- **SQL everywhere.** Works, but writes boilerplate for the parts where an ORM is at its best.

## Consequences

- The hot path reads like the SQL it executes; reviewing it for lock order is possible.
- Seats are deliberately not mapped as a child collection of `Event`. An arena has tens of
  thousands of them, and loading or cascading them through an entity graph would be a trap.
- Two styles in one codebase. The rule for which to use is the one in this record.
