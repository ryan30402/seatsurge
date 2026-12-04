package com.seatsurge.outbox;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.seatsurge.common.Sql;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OutboxRepository {

    private final JdbcClient jdbc;

    public OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(OutboxEvent event) {
        jdbc.sql("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload, created_at)
                VALUES (:id, :aggregateType, :aggregateId, :eventType, CAST(:payload AS jsonb), :createdAt)
                """)
                .param("id", event.id())
                .param("aggregateType", event.aggregateType())
                .param("aggregateId", event.aggregateId())
                .param("eventType", event.eventType())
                .param("payload", event.payload())
                .param("createdAt", Sql.ts(event.createdAt()))
                .update();
    }

    /**
     * Transaction-scoped advisory lock: at most one relay publishes at a time across all
     * instances, and the lock disappears on commit, rollback or a crashed connection.
     * A single publisher is what keeps events in the order they were written.
     */
    public boolean tryAcquireRelayLock(long lockKey) {
        return Boolean.TRUE.equals(jdbc.sql("SELECT pg_try_advisory_xact_lock(:lockKey)")
                .param("lockKey", lockKey)
                .query(Boolean.class)
                .single());
    }

    public List<OutboxEvent> findUnpublished(int limit) {
        return jdbc.sql("""
                SELECT id, aggregate_type, aggregate_id, event_type, payload::text AS payload, created_at
                  FROM outbox_events
                 WHERE published_at IS NULL
                 ORDER BY created_at, id
                 LIMIT :limit
                """)
                .param("limit", limit)
                .query((rs, rowNum) -> new OutboxEvent(
                        Sql.uuid(rs, "id"),
                        rs.getString("aggregate_type"),
                        rs.getString("aggregate_id"),
                        rs.getString("event_type"),
                        rs.getString("payload"),
                        Sql.instant(rs, "created_at")))
                .list();
    }

    public void markPublished(Collection<UUID> ids, Instant now) {
        jdbc.sql("UPDATE outbox_events SET published_at = :now WHERE id IN (:ids)")
                .param("ids", ids)
                .param("now", Sql.ts(now))
                .update();
    }

    public long countUnpublished() {
        return jdbc.sql("SELECT count(*) FROM outbox_events WHERE published_at IS NULL")
                .query(Long.class)
                .single();
    }

    public int deletePublishedBefore(Instant cutoff) {
        return jdbc.sql("DELETE FROM outbox_events WHERE published_at < :cutoff")
                .param("cutoff", Sql.ts(cutoff))
                .update();
    }
}
