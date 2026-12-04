package com.seatsurge.common;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed view of everything under {@code app.*} in application.yml.
 * Binding to records gives immutable, constructor-validated configuration.
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Security security,
        Holds holds,
        Expiry expiry,
        Outbox outbox,
        Payment payment,
        WaitingRoom waitingRoom,
        RateLimit rateLimit,
        Cors cors,
        Demo demo) {

    public record Security(Jwt jwt) {
        public record Jwt(String secret, Duration ttl, String issuer) {
        }
    }

    /**
     * @param ttl           how long a buyer has to pay before seats return to sale
     * @param redisGrace    extra lifetime of the Redis marker beyond {@code ttl}, so Redis never
     *                      frees a seat before the database reaper does
     * @param soldMarkerTtl lifetime of the "SOLD" marker that keeps sold-out traffic off the database
     */
    public record Holds(Duration ttl, Duration redisGrace, Duration soldMarkerTtl) {
    }

    public record Expiry(Duration interval, int batchSize) {
    }

    public record Outbox(Duration pollInterval, int batchSize, Duration retention) {
    }

    public record Payment(String webhookSecret, Duration webhookTolerance, boolean mockGatewayEnabled) {
    }

    /**
     * @param admitPerTick  buyers let in per tick; with {@code tick} this is the admission rate
     * @param admissionTtl  how long an admitted buyer may shop before having to queue again
     */
    public record WaitingRoom(Duration tick, int admitPerTick, Duration admissionTtl) {
    }

    public record RateLimit(boolean enabled, Bucket holds, Bucket auth) {
        public record Bucket(int capacity, double refillPerSecond) {
        }
    }

    public record Cors(List<String> allowedOrigins) {
    }

    public record Demo(boolean seed) {
    }
}
