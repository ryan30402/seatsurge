package com.seatsurge.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.seatsurge.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Runs the token-bucket Lua script against a real Redis. */
class RateLimiterTest extends IntegrationTest {

    @Autowired
    private RateLimiter rateLimiter;

    @Test
    void allowsABurstUpToCapacityThenRejectsWithARetryHint() {
        String key = "test:ratelimit:" + UUID.randomUUID();

        // Capacity 3, refilling so slowly (one token per 100 s) that the test cannot observe a refill.
        for (int i = 0; i < 3; i++) {
            assertThat(rateLimiter.tryAcquire(key, 3, 0.01).allowed()).as("request %d", i + 1).isTrue();
        }
        RateLimiter.Decision fourth = rateLimiter.tryAcquire(key, 3, 0.01);

        assertThat(fourth.allowed()).isFalse();
        assertThat(fourth.remaining()).isZero();
        assertThat(fourth.retryAfterMillis()).isPositive();
    }

    @Test
    void bucketsAreIndependentPerKey() {
        String busy = "test:ratelimit:" + UUID.randomUUID();
        String quiet = "test:ratelimit:" + UUID.randomUUID();
        rateLimiter.tryAcquire(busy, 1, 0.01);

        assertThat(rateLimiter.tryAcquire(busy, 1, 0.01).allowed()).isFalse();
        assertThat(rateLimiter.tryAcquire(quiet, 1, 0.01).allowed()).isTrue();
    }

    @Test
    void tokensComeBackOverTime() throws InterruptedException {
        String key = "test:ratelimit:" + UUID.randomUUID();
        // Capacity 1, refilling 20 tokens per second: empty for at most 50 ms.
        assertThat(rateLimiter.tryAcquire(key, 1, 20).allowed()).isTrue();

        Thread.sleep(200);

        assertThat(rateLimiter.tryAcquire(key, 1, 20).allowed()).isTrue();
    }
}
