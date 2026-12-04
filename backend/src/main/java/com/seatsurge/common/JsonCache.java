package com.seatsurge.common;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

/**
 * Cache-aside on Redis, written out explicitly instead of hidden behind annotations.
 *
 * <ul>
 *   <li><b>Fail open</b>: if Redis is slow or down, read through to the loader. The cache
 *       is an optimisation, never a dependency for correctness.</li>
 *   <li><b>TTL jitter</b>: entries get up to 10% extra lifetime so keys written together
 *       do not all expire in the same instant and stampede the database.</li>
 * </ul>
 */
@Component
public class JsonCache {

    private static final Logger log = LoggerFactory.getLogger(JsonCache.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public JsonCache(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public <T> T getOrLoad(String key, Class<T> type, Duration ttl, Supplier<T> loader) {
        String cached = read(key);
        if (cached != null) {
            try {
                return json.readValue(cached, type);
            } catch (RuntimeException e) {
                // A stale entry written by an older build: treat it as a miss and overwrite it.
                log.warn("Discarding unreadable cache entry {}", key, e);
            }
        }
        T value = loader.get();
        if (value != null) {
            write(key, json.writeValueAsString(value), ttl);
        }
        return value;
    }

    /** For payloads that are already serialised and will be written to the response as-is. */
    public String getOrLoadRaw(String key, Duration ttl, Supplier<String> loader) {
        String cached = read(key);
        if (cached != null) {
            return cached;
        }
        String value = loader.get();
        write(key, value, ttl);
        return value;
    }

    public void evict(String... keys) {
        try {
            redis.delete(List.of(keys));
        } catch (RuntimeException e) {
            log.warn("Cache eviction failed for {}; entries will age out by TTL", List.of(keys), e);
        }
    }

    private String read(String key) {
        try {
            return redis.opsForValue().get(key);
        } catch (RuntimeException e) {
            log.warn("Cache read failed for {}; falling through to the source", key, e);
            return null;
        }
    }

    private void write(String key, String value, Duration ttl) {
        try {
            redis.opsForValue().set(key, value, withJitter(ttl));
        } catch (RuntimeException e) {
            log.warn("Cache write failed for {}", key, e);
        }
    }

    private static Duration withJitter(Duration ttl) {
        long millis = ttl.toMillis();
        return Duration.ofMillis(millis + ThreadLocalRandom.current().nextLong(millis / 10 + 1));
    }
}
