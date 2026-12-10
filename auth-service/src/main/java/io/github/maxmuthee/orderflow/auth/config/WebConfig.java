package io.github.maxmuthee.orderflow.auth.config;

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

    private final AuthProperties props;
    private final RedisRateLimiter limiter;

    WebConfig(AuthProperties props, RedisRateLimiter limiter) {
        this.props = props;
        this.limiter = limiter;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        var limits = props.rateLimit();
        // per client IP: slows password guessing and signup spam
        registry.addInterceptor(interceptor("login", limits.login())).addPathPatterns("/api/auth/login");
        registry.addInterceptor(interceptor("register", limits.register())).addPathPatterns("/api/auth/register");
        registry.addInterceptor(interceptor("refresh", limits.refresh())).addPathPatterns("/api/auth/refresh");
    }

    private RateLimitInterceptor interceptor(String name, AuthProperties.Limit limit) {
        return new RateLimitInterceptor(limiter, new RateLimitPolicy(name, limit.capacity(), limit.period()),
                Set.of("POST"), RateLimitInterceptor::clientIp);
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
