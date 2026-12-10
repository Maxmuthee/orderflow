package io.github.maxmuthee.orderflow.payment.config;

import java.time.Duration;

import io.github.maxmuthee.orderflow.common.outbox.OutboxRelay;
import io.github.maxmuthee.orderflow.common.outbox.OutboxWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableScheduling
public class OutboxConfig {

    @Bean
    OutboxWriter outboxWriter(JdbcTemplate jdbc, ObjectMapper json) {
        return new OutboxWriter(jdbc, json);
    }

    @Bean
    OutboxRelay outboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate tx,
                            @Value("${orderflow.outbox.batch-size}") int batchSize) {
        return new OutboxRelay(jdbc, kafka, tx, batchSize);
    }

    @Component
    static class OutboxJobs {

        private final OutboxRelay relay;

        OutboxJobs(OutboxRelay relay) {
            this.relay = relay;
        }

        @Scheduled(fixedDelayString = "${orderflow.outbox.poll-interval-ms}")
        void publish() {
            // drain everything that is waiting, one batch at a time
            int sent;
            do {
                sent = relay.publishBatch();
            } while (sent > 0);
        }

        @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
        void purge() {
            relay.purgePublished(Duration.ofDays(7));
        }
    }
}
