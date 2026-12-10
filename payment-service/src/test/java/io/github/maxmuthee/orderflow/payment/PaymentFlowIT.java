package io.github.maxmuthee.orderflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import io.github.maxmuthee.orderflow.common.events.OrderCancelledEvent;
import io.github.maxmuthee.orderflow.common.events.OrderCreatedEvent;
import io.github.maxmuthee.orderflow.common.events.Topics;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "orderflow.outbox.poll-interval-ms=50")
class PaymentFlowIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka-native:4.4.0");

    static final RSAKey KEY = rsaKey();

    @TestConfiguration
    static class TestTokens {
        @Bean
        JwtDecoder jwtDecoder() throws Exception {
            return NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
        }
    }

    @LocalServerPort
    int port;
    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;

    @Test
    void chargesOnceRefundsOnCancelAndPublishesEachResult() {
        UUID customer = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        var created = orderCreated(order, customer, "tok_visa", 739_600);

        send(order, OrderCreatedEvent.TYPE, created);
        send(order, OrderCreatedEvent.TYPE, created); // redelivery
        await().atMost(Duration.ofSeconds(15)).until(() -> paymentStatus(order) != null);
        assertThat(paymentStatus(order)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("select count(*) from payments where order_id = ?", Long.class, order))
                .isEqualTo(1);

        send(order, OrderCancelledEvent.TYPE, new OrderCancelledEvent(UUID.randomUUID(), order, customer,
                Instant.now()));
        await().atMost(Duration.ofSeconds(15)).until(() -> "REFUNDED".equals(paymentStatus(order)));

        assertThat(resultStatuses(order, 2)).containsExactly("SUCCEEDED", "REFUNDED");

        var http = RestClient.builder().baseUrl("http://localhost:" + port)
                .defaultStatusHandler(s -> true, (req, res) -> { }).build();
        var mine = http.get().uri("/api/payments/order/" + order).header("Authorization", "Bearer " + token(customer))
                .retrieve().toEntity(new ParameterizedTypeReference<Map<String, Object>>() { });
        assertThat(mine.getStatusCode().value()).isEqualTo(200);
        assertThat(mine.getBody()).containsEntry("status", "REFUNDED");
        var stranger = http.get().uri("/api/payments/order/" + order)
                .header("Authorization", "Bearer " + token(UUID.randomUUID())).retrieve().toBodilessEntity();
        assertThat(stranger.getStatusCode().value()).isEqualTo(404);

        var notes = http.get().uri("/api/notifications").header("Authorization", "Bearer " + token(customer))
                .retrieve().body(new ParameterizedTypeReference<List<Map<String, Object>>>() { });
        assertThat(notes).extracting(n -> (String) n.get("message"))
                .anyMatch(m -> m.startsWith("Payment of KES 7,396.00 received"))
                .anyMatch(m -> m.contains("has been refunded"));
    }

    @Test
    void declinedCardFailsThePayment() {
        UUID order = UUID.randomUUID();
        send(order, OrderCreatedEvent.TYPE, orderCreated(order, UUID.randomUUID(), "tok_declined", 159_900));
        await().atMost(Duration.ofSeconds(15)).until(() -> paymentStatus(order) != null);
        assertThat(paymentStatus(order)).isEqualTo("FAILED");
        assertThat(resultStatuses(order, 1)).containsExactly("FAILED");
    }

    // --- helpers ---

    OrderCreatedEvent orderCreated(UUID order, UUID customer, String token, long total) {
        return new OrderCreatedEvent(UUID.randomUUID(), order, customer, "amina@example.co.ke", total, "KES", token,
                List.of(new OrderCreatedEvent.Line(UUID.randomUUID(), "KTL-ELEC-17", "Electric kettle 1.7 L", 1, total)), Instant.now());
    }

    void send(UUID key, String type, Object event) {
        var record = new ProducerRecord<>(Topics.ORDER_EVENTS, key.toString(), json.writeValueAsString(event));
        record.headers().add(Topics.EVENT_TYPE_HEADER, type.getBytes(StandardCharsets.UTF_8));
        kafkaTemplate.send(record).join();
    }

    String paymentStatus(UUID order) {
        return jdbc.query("select status from payments where order_id = ?", rs -> rs.next() ? rs.getString(1) : null,
                order);
    }

    List<String> resultStatuses(UUID order, int expected) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        var statuses = new java.util.ArrayList<String>();
        try (var consumer = new KafkaConsumer<>(p, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(Topics.PAYMENT_EVENTS));
            long deadline = System.currentTimeMillis() + 15_000;
            while (statuses.size() < expected && System.currentTimeMillis() < deadline) {
                for (var rec : consumer.poll(Duration.ofMillis(500))) {
                    if (order.toString().equals(rec.key())) {
                        statuses.add((String) json.readValue(rec.value(), Map.class).get("status"));
                    }
                }
            }
        }
        return statuses;
    }

    static String token(UUID user) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("orderflow-auth").subject(user.toString())
                .issuedAt(now).expiresAt(now.plusSeconds(600)).claim("roles", List.of("CUSTOMER")).build();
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
