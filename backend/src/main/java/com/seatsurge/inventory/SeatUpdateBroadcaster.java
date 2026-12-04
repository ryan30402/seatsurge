package com.seatsurge.inventory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import tools.jackson.databind.json.JsonMapper;

/**
 * Live seat-map updates over Server-Sent Events.
 *
 * <p>Each browser holds one long-lived HTTP connection to <em>one</em> instance, but a
 * seat can be sold by a request handled on <em>any</em> instance. Redis pub/sub bridges
 * the two: whoever changes a seat publishes to a channel, every instance is subscribed,
 * and each one forwards the update to the browsers connected to it.
 *
 * <p>SSE rather than WebSocket because the traffic is one-directional (server to
 * browser), it is plain HTTP so it passes proxies and load balancers untouched, and
 * the browser reconnects by itself.
 */
@Component
public class SeatUpdateBroadcaster implements MessageListener {

    public static final String CHANNEL = "seat-updates";

    private static final Logger log = LoggerFactory.getLogger(SeatUpdateBroadcaster.class);
    private static final long CONNECTION_LIFETIME_MILLIS = Duration.ofMinutes(30).toMillis();

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final Map<UUID, Set<SseEmitter>> emittersByEvent = new ConcurrentHashMap<>();

    public SeatUpdateBroadcaster(StringRedisTemplate redis, JsonMapper json, MeterRegistry registry) {
        this.redis = redis;
        this.json = json;
        Gauge.builder("seatsurge.sse.connections", this, SeatUpdateBroadcaster::connectionCount)
                .description("Browsers currently subscribed to live seat updates on this instance")
                .register(registry);
    }

    /** Announce a change to all instances. Call only after the database transaction has committed. */
    public void publish(SeatUpdate update) {
        if (update.seatIds().isEmpty()) {
            return;
        }
        String payload = json.writeValueAsString(update);
        try {
            redis.convertAndSend(CHANNEL, payload);
        } catch (RuntimeException e) {
            // Degrade to this instance's own subscribers. Other clients catch up on their next refetch.
            log.warn("Seat update fan-out via Redis failed; delivering locally only", e);
            deliver(update.eventId(), payload);
        }
    }

    /** Invoked by the Redis listener container for every message on {@link #CHANNEL}. */
    @Override
    public void onMessage(Message message, byte[] pattern) {
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            deliver(json.readValue(payload, SeatUpdate.class).eventId(), payload);
        } catch (RuntimeException e) {
            log.warn("Ignoring malformed seat update: {}", payload, e);
        }
    }

    public SseEmitter subscribe(UUID eventId) {
        SseEmitter emitter = new SseEmitter(CONNECTION_LIFETIME_MILLIS);
        Set<SseEmitter> emitters = emittersByEvent.computeIfAbsent(eventId, id -> ConcurrentHashMap.newKeySet());
        emitters.add(emitter);
        Runnable cleanup = () -> emitters.remove(emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(error -> cleanup.run());
        // An immediate first event flushes the response headers, so the browser's EventSource opens right away.
        send(emitters, emitter, SseEmitter.event().name("ready").data("ok"));
        return emitter;
    }

    /** Idle connections are closed by proxies; a comment line every 15s keeps them open. */
    @Scheduled(fixedDelayString = "15s")
    public void heartbeat() {
        emittersByEvent.values().forEach(emitters -> emitters
                .forEach(emitter -> send(emitters, emitter, SseEmitter.event().comment("keepalive"))));
    }

    int connectionCount() {
        return emittersByEvent.values().stream().mapToInt(Set::size).sum();
    }

    private void deliver(UUID eventId, String payload) {
        Set<SseEmitter> emitters = emittersByEvent.get(eventId);
        if (emitters == null) {
            return;
        }
        emitters.forEach(emitter -> send(emitters, emitter, SseEmitter.event().name("seats").data(payload)));
    }

    private static void send(Set<SseEmitter> emitters, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException e) {
            // The browser went away. Drop it; nothing to recover.
            emitters.remove(emitter);
        }
    }
}
