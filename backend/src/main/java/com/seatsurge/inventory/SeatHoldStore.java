package com.seatsurge.inventory;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.seatsurge.common.LuaScripts;
import com.seatsurge.ops.AppMetrics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * The Redis half of seat reservation: an in-memory guard in front of PostgreSQL.
 *
 * <p>During an on-sale, thousands of buyers click the same few seats. Almost all of
 * them must lose, and it is far cheaper to tell them so from memory than to let each
 * one open a database transaction. The guard is deliberately <em>not</em> the source
 * of truth: the database re-checks every winner, so a flushed or unavailable Redis
 * costs performance, never correctness.
 */
@Component
public class SeatHoldStore {

    private static final Logger log = LoggerFactory.getLogger(SeatHoldStore.class);

    public enum Result {
        /** Every requested seat is now marked for this order. */
        ACQUIRED,
        /** At least one seat is held or sold; nothing was marked. */
        TAKEN,
        /** Redis could not answer. The caller proceeds and lets the database decide. */
        UNAVAILABLE
    }

    private final StringRedisTemplate redis;
    private final LuaScripts scripts;
    private final AppMetrics metrics;

    public SeatHoldStore(StringRedisTemplate redis, LuaScripts scripts, AppMetrics metrics) {
        this.redis = redis;
        this.scripts = scripts;
        this.metrics = metrics;
    }

    public Result tryHold(UUID eventId, Collection<Long> seatIds, UUID orderId, Duration ttl) {
        try {
            Long firstConflict = redis.execute(scripts.holdSeats, keys(eventId, seatIds),
                    orderId.toString(), Long.toString(ttl.toSeconds()));
            return firstConflict != null && firstConflict == 0 ? Result.ACQUIRED : Result.TAKEN;
        } catch (RuntimeException e) {
            log.warn("Redis seat guard unavailable; deferring to the database for event {}", eventId, e);
            metrics.redisFallback("hold");
            return Result.UNAVAILABLE;
        }
    }

    /** Frees markers still owned by this order. Safe to call when the hold was never acquired. */
    public void release(UUID eventId, Collection<Long> seatIds, UUID orderId) {
        if (seatIds.isEmpty()) {
            return;
        }
        try {
            redis.execute(scripts.releaseSeats, keys(eventId, seatIds), orderId.toString());
        } catch (RuntimeException e) {
            // Not fatal: the marker expires on its own. Until then the seat is wrongly shown
            // as taken, which is the safe direction to be wrong in.
            log.warn("Could not release seat markers for order {}; they will expire by TTL", orderId, e);
            metrics.redisFallback("release");
        }
    }

    public void markSold(UUID eventId, Collection<Long> seatIds, Duration ttl) {
        if (seatIds.isEmpty()) {
            return;
        }
        try {
            redis.execute(scripts.markSold, keys(eventId, seatIds), Long.toString(ttl.toSeconds()));
        } catch (RuntimeException e) {
            log.warn("Could not write SOLD markers for event {}; the database still rejects re-sale", eventId, e);
            metrics.redisFallback("mark_sold");
        }
    }

    /** The braces are a Redis Cluster hash tag: all seats of one event map to the same slot. */
    static List<String> keys(UUID eventId, Collection<Long> seatIds) {
        return seatIds.stream().map(seatId -> "seat:{" + eventId + "}:" + seatId).toList();
    }
}
