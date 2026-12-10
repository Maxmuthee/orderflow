package io.github.maxmuthee.orderflow.common.ratelimit;

import java.time.Duration;

import io.github.bucket4j.BucketConfiguration;

/**
 * A token bucket: holds up to {@code capacity} tokens and refills them all, evenly,
 * over {@code period}. Each request takes one token; an empty bucket means HTTP 429.
 */
public record RateLimitPolicy(String name, long capacity, Duration period) {

    public BucketConfiguration toBucketConfiguration() {
        return BucketConfiguration.builder()
                .addLimit(limit -> limit.capacity(capacity).refillGreedy(capacity, period))
                .build();
    }
}
