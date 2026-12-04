package com.seatsurge.ops;

import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import org.springframework.stereotype.Component;

/**
 * Business metrics, exported at {@code /actuator/prometheus}.
 *
 * <p>Technical metrics (HTTP latency, JVM, connection pools, Kafka clients) come from
 * Spring Boot for free. These are the ones only the application can know, and the ones
 * an on-call engineer actually pages on: are holds succeeding, where are they rejected,
 * is the outbox draining.
 */
@Component
public class AppMetrics {

    private final MeterRegistry registry;

    public AppMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** @param result success | rejected_redis | rejected_db | duplicate | not_admitted | invalid */
    public void holdAttempt(String result, long startNanos) {
        registry.counter("seatsurge.holds", "result", result).increment();
        Timer.builder("seatsurge.hold.duration")
                .tag("result", result)
                .publishPercentileHistogram()
                .register(registry)
                .record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
    }

    /** @param status CONFIRMED | CANCELLED | EXPIRED */
    public void orderClosed(String status, int count) {
        registry.counter("seatsurge.orders.closed", "status", status).increment(count);
    }

    public void outboxPublished(int count) {
        registry.counter("seatsurge.outbox.published").increment(count);
    }

    public void rateLimited(String bucket) {
        registry.counter("seatsurge.ratelimit.rejected", "bucket", bucket).increment();
    }

    public void redisFallback(String operation) {
        registry.counter("seatsurge.redis.fallback", "operation", operation).increment();
    }

    public void webhook(String outcome) {
        registry.counter("seatsurge.payment.webhooks", "outcome", outcome).increment();
    }

    public void waitingRoomAdmitted(long count) {
        registry.counter("seatsurge.waitingroom.admitted").increment(count);
    }
}
