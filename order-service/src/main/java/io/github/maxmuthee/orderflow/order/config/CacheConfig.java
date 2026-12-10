package io.github.maxmuthee.orderflow.order.config;

import java.time.Duration;

import io.github.maxmuthee.orderflow.order.product.ProductViews.ProductPage;
import io.github.maxmuthee.orderflow.order.product.ProductViews.ProductView;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import tools.jackson.databind.ObjectMapper;

/**
 * Each cache stores one known type as plain JSON, so entries are readable in redis-cli
 * and no class names end up in Redis.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String PRODUCT = "product";
    public static final String PRODUCTS = "products";

    @Bean
    RedisCacheManagerBuilderCustomizer caches(ObjectMapper json) {
        return builder -> builder
                // stock in a cached product can lag by up to 30 s; placing an order always checks live stock
                .withCacheConfiguration(PRODUCT, typed(json, ProductView.class, Duration.ofSeconds(30)))
                .withCacheConfiguration(PRODUCTS, typed(json, ProductPage.class, Duration.ofSeconds(30)));
    }

    static <T> RedisCacheConfiguration typed(ObjectMapper json, Class<T> type, Duration ttl) {
        return RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(ttl)
                .disableCachingNullValues()
                .serializeValuesWith(SerializationPair.fromSerializer(new JacksonJsonRedisSerializer<>(json, type)));
    }
}
