package io.github.maxmuthee.orderflow.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import io.github.maxmuthee.orderflow.common.events.PaymentResultEvent;
import io.github.maxmuthee.orderflow.common.events.Topics;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "orderflow.outbox.poll-interval-ms=50")
class OrderFlowIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka-native:4.4.0");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProps(DynamicPropertyRegistry r) {
        r.add("spring.data.redis.host", redis::getHost);
        r.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    /** Stands in for auth-service: tokens are signed and verified with a key made for this test run. */
    static final RSAKey KEY = rsaKey();

    @TestConfiguration
    static class TestTokens {
        @Bean
        JwtDecoder jwtDecoder() throws Exception {
            return NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
        }
    }

    // seeded by V2__seed_products.sql
    static final UUID KETTLE = UUID.fromString("0193a0c4-0000-7000-8000-000000000001");
    static final UUID TEA = UUID.fromString("0193a0c4-0000-7000-8000-000000000004");
    static final UUID BLENDER = UUID.fromString("0193a0c4-0000-7000-8000-000000000006");

    static final ParameterizedTypeReference<Map<String, Object>> MAP = new ParameterizedTypeReference<>() {
    };

    @LocalServerPort
    int port;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;
    @Autowired
    ObjectMapper json;

    RestClient http;
    UUID customer;
    String token;

    @BeforeEach
    void setUp() {
        http = RestClient.builder().baseUrl("http://localhost:" + port)
                .defaultStatusHandler(s -> true, (req, res) -> { })
                .build();
        customer = UUID.randomUUID();
        token = token(customer, "CUSTOMER");
    }

    @Test
    void placedOrderIsPublishedAndBecomesPaid() throws Exception {
        var res = place(token, null, Map.of("productId", KETTLE, "quantity", 2), Map.of("productId", TEA, "quantity", 3));
        assertThat(res.getStatusCode().value()).isEqualTo(201);
        String orderId = (String) res.getBody().get("id");
        // 2 x 3,499.00 + 3 x 799.00, priced by the server
        assertThat(((Number) res.getBody().get("totalCents")).longValue()).isEqualTo(2 * 349900 + 3 * 79900);
        assertThat(res.getBody()).containsEntry("status", "PENDING_PAYMENT");

        ConsumerRecord<String, String> created = awaitEvent(orderId, "OrderCreated");
        Map<?, ?> payload = json.readValue(created.value(), Map.class);
        assertThat(payload.get("paymentToken")).isEqualTo("tok_visa");
        assertThat(payload.get("customerId")).isEqualTo(customer.toString());

        var paid = paymentResult(orderId, PaymentResultEvent.Status.SUCCEEDED);
        send(paid);
        await().atMost(Duration.ofSeconds(10)).until(() -> "PAID".equals(getOrder(token, orderId).getBody().get("status")));

        // a redelivered event is ignored, not applied twice
        send(paid);
        assertThat(jdbc.queryForObject("select count(*) from processed_events where event_id = ?", Long.class,
                paid.eventId())).isEqualTo(1);
    }

    @Test
    void failedPaymentReturnsStock() {
        int before = stock(BLENDER);
        var res = place(token, null, Map.of("productId", BLENDER, "quantity", 2));
        assertThat(res.getStatusCode().value()).isEqualTo(201);
        String orderId = (String) res.getBody().get("id");
        assertThat(stock(BLENDER)).isEqualTo(before - 2);

        send(paymentResult(orderId, PaymentResultEvent.Status.FAILED));
        await().atMost(Duration.ofSeconds(10))
                .until(() -> "PAYMENT_FAILED".equals(getOrder(token, orderId).getBody().get("status")));
        assertThat(stock(BLENDER)).isEqualTo(before);

        // a failed order can no longer be cancelled
        assertThat(cancel(token, orderId).getStatusCode().value()).isEqualTo(409);
    }

    @Test
    void ordersAreProtectedIdempotentAndStockChecked() {
        var first = place(token, "checkout-42", Map.of("productId", TEA, "quantity", 1));
        var retry = place(token, "checkout-42", Map.of("productId", TEA, "quantity", 1));
        assertThat(first.getStatusCode().value()).isEqualTo(201);
        assertThat(retry.getStatusCode().value()).isEqualTo(200);
        assertThat(retry.getBody().get("id")).isEqualTo(first.getBody().get("id"));
        String orderId = (String) first.getBody().get("id");

        // someone else's order looks like it does not exist
        String stranger = token(UUID.randomUUID(), "CUSTOMER");
        assertThat(getOrder(stranger, orderId).getStatusCode().value()).isEqualTo(404);
        assertThat(cancel(stranger, orderId).getStatusCode().value()).isEqualTo(404);
        assertThat(getOrder(token(UUID.randomUUID(), "ADMIN"), orderId).getStatusCode().value()).isEqualTo(200);

        // more than is in stock
        var tooMany = place(token, null, Map.of("productId", BLENDER, "quantity", 100));
        assertThat(tooMany.getStatusCode().value()).isEqualTo(409);

        // owner cancels: stock comes back and payment-service is told
        int before = stock(TEA);
        var cancelled = cancel(token, orderId);
        assertThat(cancelled.getBody()).containsEntry("status", "CANCELLED");
        assertThat(stock(TEA)).isEqualTo(before + 1);
        awaitEvent(orderId, "OrderCancelled");
    }

    @Test
    void catalogIsPubliclyCacheableButOrdersAreNot() {
        var catalog = http.get().uri("/api/products").retrieve().toBodilessEntity();
        assertThat(catalog.getHeaders().getCacheControl()).isEqualTo("max-age=30, public");
        var orders = http.get().uri("/api/orders").header("Authorization", "Bearer " + token).retrieve()
                .toBodilessEntity();
        assertThat(orders.getHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    void cursorPagingVisitsEveryOrderOnceNewestFirst() {
        List<String> placed = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            placed.add((String) place(token, null, Map.of("productId", TEA, "quantity", 1)).getBody().get("id"));
        }
        List<String> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            String uri = "/api/orders?limit=2" + (cursor == null ? "" : "&cursor=" + cursor);
            var page = http.get().uri(uri).header("Authorization", "Bearer " + token).retrieve().toEntity(MAP).getBody();
            @SuppressWarnings("unchecked")
            var items = (List<Map<String, Object>>) page.get("items");
            items.forEach(o -> seen.add((String) o.get("id")));
            cursor = (String) page.get("nextCursor");
            pages++;
        } while (cursor != null);

        assertThat(pages).isEqualTo(3);
        assertThat(seen).hasSize(5).doesNotHaveDuplicates().containsExactlyElementsOf(placed.reversed());
    }

    // --- helpers ---

    @SafeVarargs
    final ResponseEntity<Map<String, Object>> place(String bearer, String idempotencyKey, Map<String, Object>... lines) {
        var req = http.post().uri("/api/orders").header("Authorization", "Bearer " + bearer)
                .body(Map.of("items", List.of(lines)));
        if (idempotencyKey != null) {
            req = req.header("Idempotency-Key", idempotencyKey);
        }
        return req.retrieve().toEntity(MAP);
    }

    ResponseEntity<Map<String, Object>> getOrder(String bearer, String id) {
        return http.get().uri("/api/orders/" + id).header("Authorization", "Bearer " + bearer).retrieve().toEntity(MAP);
    }

    ResponseEntity<Map<String, Object>> cancel(String bearer, String id) {
        return http.post().uri("/api/orders/" + id + "/cancel").header("Authorization", "Bearer " + bearer)
                .retrieve().toEntity(MAP);
    }

    int stock(UUID product) {
        return jdbc.queryForObject("select stock from products where id = ?", Integer.class, product);
    }

    PaymentResultEvent paymentResult(String orderId, PaymentResultEvent.Status status) {
        return new PaymentResultEvent(UUID.randomUUID(), UUID.fromString(orderId), customer, UUID.randomUUID(),
                status, status == PaymentResultEvent.Status.FAILED ? "card_declined" : null, 1, "KES", Instant.now());
    }

    void send(PaymentResultEvent event) {
        var record = new ProducerRecord<>(Topics.PAYMENT_EVENTS, event.orderId().toString(),
                json.writeValueAsString(event));
        record.headers().add(Topics.EVENT_TYPE_HEADER, PaymentResultEvent.TYPE.getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(record).join();
    }

    ConsumerRecord<String, String> awaitEvent(String orderId, String type) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (var consumer = new KafkaConsumer<>(p, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(Topics.ORDER_EVENTS));
            long deadline = System.currentTimeMillis() + 15_000;
            while (System.currentTimeMillis() < deadline) {
                for (var rec : consumer.poll(Duration.ofMillis(500))) {
                    var header = rec.headers().lastHeader(Topics.EVENT_TYPE_HEADER);
                    if (orderId.equals(rec.key()) && header != null
                            && type.equals(new String(header.value(), StandardCharsets.UTF_8))) {
                        return rec;
                    }
                }
            }
        }
        throw new AssertionError("no " + type + " event for order " + orderId);
    }

    static String token(UUID user, String role) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("orderflow-auth").subject(user.toString())
                .issuedAt(now).expiresAt(now.plusSeconds(600))
                .claim("email", "test-" + user + "@example.co.ke").claim("roles", List.of(role)).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(KEY)))
                .encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }

    static RSAKey rsaKey() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            KeyPair pair = gen.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey(pair.getPrivate())
                    .keyID("test").build();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
