package io.github.maxmuthee.orderflow.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "orderflow.admin.email=admin@test.local",
        "orderflow.admin.password=admin-pass-123"})
class AuthFlowIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProps(DynamicPropertyRegistry r) {
        r.add("spring.data.redis.host", redis::getHost);
        r.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    private static final ParameterizedTypeReference<Map<String, Object>> MAP = new ParameterizedTypeReference<>() {
    };

    @LocalServerPort
    int port;

    RestClient http;
    /** Each test gets its own client IP so rate-limit buckets do not leak between tests. */
    String ip;

    @BeforeEach
    void setUp() {
        ip = "10.1." + (int) (Math.random() * 250) + "." + (int) (Math.random() * 250);
        http = RestClient.builder().baseUrl("http://localhost:" + port)
                .defaultHeader("X-Forwarded-For", ip)
                .defaultStatusHandler(s -> true, (req, res) -> { })
                .build();
    }

    ResponseEntity<Map<String, Object>> post(String path, Object body) {
        return http.post().uri(path).body(body).retrieve().toEntity(MAP);
    }

    ResponseEntity<Map<String, Object>> get(String path, String token) {
        return http.get().uri(path).header("Authorization", "Bearer " + token).retrieve().toEntity(MAP);
    }

    String newEmail() {
        return "wanjiru." + UUID.randomUUID().toString().substring(0, 8) + "@example.co.ke";
    }

    Map<String, Object> registerAndLogin(String email) {
        assertThat(post("/api/auth/register", Map.of("email", email, "password", "correct-horse-9",
                "fullName", "Wanjiru Kamau")).getStatusCode().value()).isEqualTo(201);
        var login = post("/api/auth/login", Map.of("email", email, "password", "correct-horse-9"));
        assertThat(login.getStatusCode().value()).isEqualTo(200);
        return login.getBody();
    }

    @Test
    void registerLoginAndReadProfile() {
        String email = newEmail();
        var tokens = registerAndLogin(email);
        assertThat(tokens).containsKeys("accessToken", "refreshToken").containsEntry("tokenType", "Bearer");

        var me = get("/api/users/me", (String) tokens.get("accessToken"));
        assertThat(me.getStatusCode().value()).isEqualTo(200);
        assertThat(me.getBody()).containsEntry("email", email).containsEntry("role", "CUSTOMER");
    }

    @Test
    void duplicateEmailIsRejectedIgnoringCase() {
        String email = newEmail();
        registerAndLogin(email);
        var again = post("/api/auth/register", Map.of("email", email.toUpperCase(), "password", "another-pass-1",
                "fullName", "Someone Else"));
        assertThat(again.getStatusCode().value()).isEqualTo(409);
    }

    @Test
    void invalidInputListsEachField() {
        var res = post("/api/auth/register", Map.of("email", "not-an-email", "password", "short", "fullName", ""));
        assertThat(res.getStatusCode().value()).isEqualTo(400);
        @SuppressWarnings("unchecked")
        var errors = (Map<String, String>) res.getBody().get("errors");
        assertThat(errors).containsKeys("email", "password", "fullName");
    }

    @Test
    void wrongPasswordAndUnknownEmailLookTheSame() {
        String email = newEmail();
        registerAndLogin(email);
        var wrong = post("/api/auth/login", Map.of("email", email, "password", "wrong-password"));
        var unknown = post("/api/auth/login", Map.of("email", newEmail(), "password", "wrong-password"));
        assertThat(wrong.getStatusCode().value()).isEqualTo(401);
        assertThat(unknown.getStatusCode().value()).isEqualTo(401);
        assertThat(wrong.getBody().get("detail")).isEqualTo(unknown.getBody().get("detail"));
    }

    @Test
    void refreshTokensRotateAndReuseRevokesTheFamily() {
        var tokens = registerAndLogin(newEmail());
        String r1 = (String) tokens.get("refreshToken");

        var second = post("/api/auth/refresh", Map.of("refreshToken", r1));
        assertThat(second.getStatusCode().value()).isEqualTo(200);
        String r2 = (String) second.getBody().get("refreshToken");
        assertThat(r2).isNotEqualTo(r1);

        // r1 was already used: treat it as stolen
        assertThat(post("/api/auth/refresh", Map.of("refreshToken", r1)).getStatusCode().value()).isEqualTo(401);
        // and the legitimate newer token dies with it
        assertThat(post("/api/auth/refresh", Map.of("refreshToken", r2)).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void logoutRevokesRefreshToken() {
        var tokens = registerAndLogin(newEmail());
        String r1 = (String) tokens.get("refreshToken");
        assertThat(http.post().uri("/api/auth/logout").body(Map.of("refreshToken", r1)).retrieve()
                .toBodilessEntity().getStatusCode().value()).isEqualTo(204);
        assertThat(post("/api/auth/refresh", Map.of("refreshToken", r1)).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void adminRoutesNeedTheAdminRole() {
        var customer = registerAndLogin(newEmail());
        assertThat(get("/api/admin/users", (String) customer.get("accessToken")).getStatusCode().value())
                .isEqualTo(403);

        var admin = post("/api/auth/login", Map.of("email", "admin@test.local", "password", "admin-pass-123"));
        assertThat(admin.getStatusCode().value()).isEqualTo(200);
        var list = get("/api/admin/users?size=5", (String) admin.getBody().get("accessToken"));
        assertThat(list.getStatusCode().value()).isEqualTo(200);
        assertThat((List<?>) list.getBody().get("content")).isNotEmpty();
    }

    @Test
    void missingOrBadTokenIs401() {
        assertThat(get("/api/users/me", "not.a.jwt").getStatusCode().value()).isEqualTo(401);
        assertThat(http.get().uri("/api/users/me").retrieve().toBodilessEntity().getStatusCode().value())
                .isEqualTo(401);
    }

    @Test
    void registerIsRateLimitedPerIp() {
        int lastStatus = 0;
        ResponseEntity<Map<String, Object>> res = null;
        for (int i = 0; i < 6; i++) {
            res = post("/api/auth/register", Map.of("email", newEmail(), "password", "correct-horse-9",
                    "fullName", "Otieno Ochieng"));
            lastStatus = res.getStatusCode().value();
        }
        assertThat(lastStatus).isEqualTo(429);
        assertThat(res.getHeaders().getFirst("Retry-After")).isNotBlank();
        assertThat(res.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("0");
    }

    @Test
    void jwksPublishesOnlyThePublicKey() {
        var jwks = http.get().uri("/.well-known/jwks.json").retrieve().toEntity(MAP).getBody();
        @SuppressWarnings("unchecked")
        var keys = (List<Map<String, Object>>) jwks.get("keys");
        assertThat(keys).hasSize(1);
        assertThat(keys.getFirst()).containsEntry("kty", "RSA").containsKeys("n", "e", "kid").doesNotContainKey("d");
    }
}
