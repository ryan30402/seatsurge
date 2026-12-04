package com.seatsurge.queue;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.seatsurge.catalog.EventService;
import com.seatsurge.common.AppProperties;
import com.seatsurge.common.LuaScripts;
import com.seatsurge.ops.AppMetrics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * A virtual waiting room: back-pressure for on-sale spikes.
 *
 * <p>When far more people arrive than the purchase path can serve, letting them all
 * in just means everyone times out. Instead buyers line up in a Redis sorted set and a
 * scheduler admits a fixed number per tick. That caps the load on the database at a
 * rate we choose, and makes the experience fair (first come, first served) and honest
 * (you can see your place in line).
 *
 * <pre>
 * queue:{eventId}                 sorted set   member = userId, score = arrival sequence
 * queue:{eventId}:seq             counter      source of the arrival sequence
 * queue:{eventId}:admit:{userId}  string+TTL   exists while the buyer may shop
 * queue:active-events             set          events that currently have a line
 * </pre>
 */
@Service
public class WaitingRoomService {

    private static final Logger log = LoggerFactory.getLogger(WaitingRoomService.class);
    private static final String ACTIVE_EVENTS = "queue:active-events";

    private final StringRedisTemplate redis;
    private final LuaScripts scripts;
    private final EventService eventService;
    private final AppMetrics metrics;
    private final int admitPerTick;
    private final Duration admissionTtl;

    public WaitingRoomService(StringRedisTemplate redis, LuaScripts scripts, EventService eventService,
            AppMetrics metrics, AppProperties properties) {
        this.redis = redis;
        this.scripts = scripts;
        this.eventService = eventService;
        this.metrics = metrics;
        this.admitPerTick = properties.waitingRoom().admitPerTick();
        this.admissionTtl = properties.waitingRoom().admissionTtl();
    }

    /** Gets in line, or reports the current place if already in it. Idempotent. */
    public QueueStatus join(UUID eventId, UUID userId) {
        if (!eventService.getPublic(eventId).waitingRoomEnabled()) {
            return QueueStatus.notRequired();
        }
        List<?> reply = redis.execute(scripts.queueJoin,
                List.of(queueKey(eventId), queueKey(eventId) + ":seq", admitKey(eventId, userId)),
                userId.toString());
        redis.opsForSet().add(ACTIVE_EVENTS, eventId.toString());
        return toStatus(reply);
    }

    public QueueStatus status(UUID eventId, UUID userId) {
        if (!eventService.getPublic(eventId).waitingRoomEnabled()) {
            return QueueStatus.notRequired();
        }
        Long secondsLeft = redis.getExpire(admitKey(eventId, userId));
        if (secondsLeft != null && secondsLeft > 0) {
            return QueueStatus.admitted(secondsLeft);
        }
        Long rank = redis.opsForZSet().rank(queueKey(eventId), userId.toString());
        return rank == null ? QueueStatus.notQueued() : QueueStatus.waiting(rank + 1);
    }

    /** Checked on the purchase path for events that have a waiting room. */
    public boolean isAdmitted(UUID eventId, UUID userId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(admitKey(eventId, userId)));
        } catch (RuntimeException e) {
            // Fail open, consistently with the other Redis-backed guards: if Redis is down the
            // line cannot move at all, and blocking every sale is worse than letting the
            // database constraints and connection pool absorb the load.
            log.warn("Waiting room unavailable; admitting user {} for event {}", userId, eventId, e);
            metrics.redisFallback("waiting_room");
            return true;
        }
    }

    /** Moves the line forward. Runs on every instance; a short Redis lock makes one of them act per tick. */
    @Scheduled(fixedDelayString = "${app.waiting-room.tick:1s}")
    public void admitNextBatch() {
        try {
            Set<String> eventIds = redis.opsForSet().members(ACTIVE_EVENTS);
            if (eventIds == null) {
                return;
            }
            for (String eventId : eventIds) {
                admit(UUID.fromString(eventId));
            }
        } catch (RuntimeException e) {
            log.warn("Waiting room tick failed; will retry", e);
        }
    }

    private void admit(UUID eventId) {
        String lockKey = queueKey(eventId) + ":tick-lock";
        // Without this, N instances would each admit a batch and the rate would scale with replicas.
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lockKey, "1", Duration.ofMillis(900)))) {
            return;
        }
        List<?> reply = redis.execute(scripts.queueAdmit, List.of(queueKey(eventId)),
                Integer.toString(admitPerTick), Long.toString(admissionTtl.toSeconds()), queueKey(eventId) + ":admit:");
        long admitted = ((Number) reply.get(0)).longValue();
        long stillWaiting = ((Number) reply.get(1)).longValue();
        if (admitted > 0) {
            metrics.waitingRoomAdmitted(admitted);
        }
        if (stillWaiting == 0) {
            redis.opsForSet().remove(ACTIVE_EVENTS, eventId.toString());
        }
    }

    private static QueueStatus toStatus(List<?> reply) {
        boolean admitted = ((Number) reply.get(0)).longValue() == 1;
        long position = ((Number) reply.get(1)).longValue();
        long secondsLeft = ((Number) reply.get(2)).longValue();
        return admitted ? QueueStatus.admitted(secondsLeft) : QueueStatus.waiting(position);
    }

    /** The braces are a Redis Cluster hash tag: every key of one event's queue shares a slot. */
    private static String queueKey(UUID eventId) {
        return "queue:{" + eventId + "}";
    }

    private static String admitKey(UUID eventId, UUID userId) {
        return queueKey(eventId) + ":admit:" + userId;
    }
}
