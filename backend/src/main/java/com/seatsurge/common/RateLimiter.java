package com.seatsurge.common;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Distributed token-bucket limiter. The bucket lives in Redis, so the limit applies
 * across every application instance rather than per JVM.
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    public record Decision(boolean allowed, long remaining, long retryAfterMillis) {
    }

    private final StringRedisTemplate redis;
    private final LuaScripts scripts;

    public RateLimiter(StringRedisTemplate redis, LuaScripts scripts) {
        this.redis = redis;
        this.scripts = scripts;
    }

    public Decision tryAcquire(String key, int capacity, double refillPerSecond) {
        try {
            List<?> reply = redis.execute(scripts.tokenBucket, List.of(key),
                    Integer.toString(capacity), Double.toString(refillPerSecond), "1");
            long allowed = ((Number) reply.get(0)).longValue();
            long remaining = ((Number) reply.get(1)).longValue();
            long retryAfterMillis = ((Number) reply.get(2)).longValue();
            return new Decision(allowed == 1, remaining, retryAfterMillis);
        } catch (RuntimeException e) {
            // Fail open: losing rate limiting for a moment is better than rejecting every buyer
            // because Redis blipped. The database constraints still protect correctness.
            log.warn("Rate limiter unavailable, allowing request for {}", key, e);
            return new Decision(true, capacity, 0);
        }
    }
}
