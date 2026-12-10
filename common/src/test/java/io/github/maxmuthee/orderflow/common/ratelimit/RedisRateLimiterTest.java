package io.github.maxmuthee.orderflow.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class RedisRateLimiterTest {

    @Test
    void startsAndFailsOpenWithoutRedis() {
        // nothing listens on port 1: creating the limiter must not throw (it used to,
        // which stopped auth-service and order-service from booting on a slow machine)
        var limiter = new RedisRateLimiter("127.0.0.1", 1);
        var decision = limiter.tryConsume(new RateLimitPolicy("login", 5, Duration.ofMinutes(1)), "10.0.0.7");
        assertThat(decision.allowed()).isTrue();
        assertThat(decision.remaining()).isEqualTo(-1);
        limiter.destroy();
    }
}
