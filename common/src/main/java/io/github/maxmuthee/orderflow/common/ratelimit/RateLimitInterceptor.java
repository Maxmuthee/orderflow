package io.github.maxmuthee.orderflow.common.ratelimit;

import java.util.Set;
import java.util.function.Function;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Applies one policy to the HTTP methods given. It runs after Spring Security,
 * so the key function can use the authenticated user as well as the client IP.
 */
public class RateLimitInterceptor implements HandlerInterceptor {

    private final RedisRateLimiter limiter;
    private final RateLimitPolicy policy;
    private final Set<String> methods;
    private final Function<HttpServletRequest, String> keyFn;

    public RateLimitInterceptor(RedisRateLimiter limiter, RateLimitPolicy policy, Set<String> methods,
                                Function<HttpServletRequest, String> keyFn) {
        this.limiter = limiter;
        this.policy = policy;
        this.methods = methods;
        this.keyFn = keyFn;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!methods.contains(request.getMethod())) {
            return true;
        }
        RedisRateLimiter.Decision d = limiter.tryConsume(policy, keyFn.apply(request));
        response.setHeader("X-RateLimit-Limit", Long.toString(d.limit()));
        if (d.remaining() >= 0) {
            response.setHeader("X-RateLimit-Remaining", Long.toString(d.remaining()));
        }
        if (d.allowed()) {
            return true;
        }
        long retrySeconds = Math.max(1, (d.retryAfter().toMillis() + 999) / 1000);
        response.setStatus(429);
        response.setHeader("Retry-After", Long.toString(retrySeconds));
        response.setContentType("application/problem+json");
        response.getWriter().write("""
                {"type":"about:blank","title":"Too Many Requests","status":429,\
                "detail":"Rate limit '%s' exceeded. Try again in %d s."}""".formatted(policy.name(), retrySeconds));
        return false;
    }

    /** Client IP, after Tomcat has applied X-Forwarded-For from a trusted proxy. */
    public static String clientIp(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
