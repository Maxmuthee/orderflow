package io.github.maxmuthee.orderflow.auth.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("orderflow")
public record AuthProperties(Jwt jwt, Admin admin, Limits rateLimit) {

    /**
     * @param privateKeyPem PKCS#8 RSA key. When empty a key is generated at startup,
     *                      which is fine for one local instance but not for production.
     */
    public record Jwt(String issuer, Duration accessTokenTtl, Duration refreshTokenTtl, String privateKeyPem) {
    }

    /** Optional first admin, created at startup if the email is not taken. */
    public record Admin(String email, String password) {
    }

    public record Limits(Limit login, Limit register, Limit refresh) {
    }

    public record Limit(long capacity, Duration period) {
    }
}
