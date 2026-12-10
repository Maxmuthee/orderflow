package io.github.maxmuthee.orderflow.common.ratelimit;

import java.time.Duration;

import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;

/**
 * Bucket4j buckets stored in Redis, so every instance of a service shares the same
 * counters. If Redis is unreachable the limiter fails open: it lets the request through
 * and logs, because a cache outage should not take the API down with it.
 * The connection is opened on first use, so a slow or absent Redis never stops the
 * service from starting.
 */
public class RedisRateLimiter implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private final RedisClient client;
    private volatile StatefulRedisConnection<String, byte[]> connection;
    private volatile ProxyManager<String> buckets;

    public RedisRateLimiter(String host, int port) {
        this.client = RedisClient.create(RedisURI.builder().withHost(host).withPort(port)
                .withTimeout(Duration.ofSeconds(2)).build());
    }

    private ProxyManager<String> buckets() {
        ProxyManager<String> b = buckets;
        if (b == null) {
            synchronized (this) {
                if (buckets == null) {
                    // lettuce reconnects by itself once this first connection exists
                    connection = client.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));
                    buckets = Bucket4jLettuce.casBasedBuilder(connection)
                            .expirationAfterWrite(ExpirationAfterWriteStrategy
                                    .basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(10)))
                            .build();
                }
                b = buckets;
            }
        }
        return b;
    }

    public Decision tryConsume(RateLimitPolicy policy, String subject) {
        String key = "ratelimit:" + policy.name() + ":" + subject;
        BucketConfiguration config = policy.toBucketConfiguration();
        try {
            ConsumptionProbe probe = buckets().builder().build(key, () -> config).tryConsumeAndReturnRemaining(1);
            return new Decision(probe.isConsumed(), policy.capacity(), probe.getRemainingTokens(),
                    Duration.ofNanos(probe.getNanosToWaitForRefill()));
        } catch (RuntimeException e) {
            log.warn("rate limiter unavailable, allowing request: {}", e.toString());
            return new Decision(true, policy.capacity(), -1, Duration.ZERO);
        }
    }

    @Override
    public void destroy() {
        if (connection != null) {
            connection.close();
        }
        client.shutdown();
    }

    /** remaining is -1 when the limiter failed open and the real count is unknown. */
    public record Decision(boolean allowed, long limit, long remaining, Duration retryAfter) {
    }
}
