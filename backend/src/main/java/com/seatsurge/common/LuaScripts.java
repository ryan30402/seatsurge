package com.seatsurge.common;

import java.util.List;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * The Lua scripts under {@code resources/redis}. Each one is a small atomic state
 * transition; Redis executes a script without interleaving other commands, which is
 * what makes check-then-set safe without a distributed lock.
 *
 * <p>Spring caches the SHA-1 and calls EVALSHA, falling back to EVAL on a cache miss.
 */
@Component
@SuppressWarnings("rawtypes")
public class LuaScripts {

    public final RedisScript<Long> holdSeats = load("hold_seats", Long.class);
    public final RedisScript<Long> releaseSeats = load("release_seats", Long.class);
    public final RedisScript<Long> markSold = load("mark_sold", Long.class);
    public final RedisScript<List> tokenBucket = load("token_bucket", List.class);
    public final RedisScript<List> queueJoin = load("queue_join", List.class);
    public final RedisScript<List> queueAdmit = load("queue_admit", List.class);

    private static <T> RedisScript<T> load(String name, Class<T> resultType) {
        return RedisScript.of(new ClassPathResource("redis/" + name + ".lua"), resultType);
    }
}
