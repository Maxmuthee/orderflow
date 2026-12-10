package io.github.maxmuthee.orderflow.order.config;

import java.time.Duration;
import java.util.Set;

import io.github.maxmuthee.orderflow.common.ratelimit.RateLimitInterceptor;
import io.github.maxmuthee.orderflow.common.ratelimit.RateLimitPolicy;
import io.github.maxmuthee.orderflow.common.ratelimit.RedisRateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final RedisRateLimiter limiter;
    private final RateLimitPolicy createOrder;

    WebConfig(RedisRateLimiter limiter,
              @Value("${orderflow.rate-limit.create-order.capacity}") long capacity,
              @Value("${orderflow.rate-limit.create-order.period}") Duration period) {
        this.limiter = limiter;
        this.createOrder = new RateLimitPolicy("create-order", capacity, period);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // per signed-in user, so one busy office behind a single IP is not throttled as a whole
        registry.addInterceptor(new RateLimitInterceptor(limiter, createOrder, Set.of("POST"),
                        req -> req.getUserPrincipal() != null ? req.getUserPrincipal().getName()
                                : RateLimitInterceptor.clientIp(req)))
                .addPathPatterns("/api/orders");
    }

    @Configuration
    static class LimiterConfig {
        @Bean
        RedisRateLimiter redisRateLimiter(@Value("${spring.data.redis.host}") String host,
                                          @Value("${spring.data.redis.port}") int port) {
            return new RedisRateLimiter(host, port);
        }
    }
}
