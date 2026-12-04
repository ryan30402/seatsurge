package com.seatsurge.common;

import com.seatsurge.ops.AppMetrics;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AppProperties properties;
    private final RateLimiter rateLimiter;
    private final AppMetrics metrics;

    public WebConfig(AppProperties properties, RateLimiter rateLimiter, AppMetrics metrics) {
        this.properties = properties;
        this.rateLimiter = rateLimiter;
        this.metrics = metrics;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        AppProperties.RateLimit limits = properties.rateLimit();
        if (!limits.enabled()) {
            return;
        }
        // The purchase endpoint is what bots hammer; credentials endpoints are what attackers brute-force.
        registry.addInterceptor(new RateLimitInterceptor("holds", limits.holds(), rateLimiter, metrics))
                .addPathPatterns("/api/v1/events/*/holds");
        registry.addInterceptor(new RateLimitInterceptor("auth", limits.auth(), rateLimiter, metrics))
                .addPathPatterns("/api/v1/auth/**");
    }
}
