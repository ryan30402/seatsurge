package com.seatsurge.common;

import java.security.Principal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.seatsurge.common.AppProperties.RateLimit.Bucket;
import com.seatsurge.ops.AppMetrics;

import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Applies one named bucket to the routes it is registered for. Runs after Spring
 * Security, so authenticated callers are limited per account and anonymous callers
 * per client address.
 */
public class RateLimitInterceptor implements HandlerInterceptor {

    private final String name;
    private final Bucket bucket;
    private final RateLimiter limiter;
    private final AppMetrics metrics;

    public RateLimitInterceptor(String name, Bucket bucket, RateLimiter limiter, AppMetrics metrics) {
        this.name = name;
        this.bucket = bucket;
        this.limiter = limiter;
        this.metrics = metrics;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equals(request.getMethod())) {
            return true;
        }
        Principal principal = request.getUserPrincipal();
        String subject = principal != null ? "user:" + principal.getName() : "ip:" + request.getRemoteAddr();

        RateLimiter.Decision decision =
                limiter.tryAcquire("ratelimit:" + name + ":" + subject, bucket.capacity(), bucket.refillPerSecond());
        response.setHeader("X-RateLimit-Remaining", Long.toString(decision.remaining()));
        if (decision.allowed()) {
            return true;
        }
        metrics.rateLimited(name);
        long retryAfterSeconds = Math.max(1, (decision.retryAfterMillis() + 999) / 1000);
        response.setHeader("Retry-After", Long.toString(retryAfterSeconds));
        throw ApiException.tooManyRequests("Too many requests; retry in " + retryAfterSeconds + "s");
    }
}
