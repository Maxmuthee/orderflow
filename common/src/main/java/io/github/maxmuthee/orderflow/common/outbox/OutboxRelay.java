package io.github.maxmuthee.orderflow.common.outbox;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import java.nio.charset.StandardCharsets;

import io.github.maxmuthee.orderflow.common.events.Topics;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves committed outbox rows to Kafka. Rows are locked with FOR UPDATE SKIP LOCKED,
 * so several instances can run the relay without sending the same row twice at once.
 * If a send fails the transaction rolls back and the rows are retried on the next tick:
 * delivery is at-least-once, and consumers deduplicate by eventId.
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;
    private final int batchSize;

    public OutboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate tx, int batchSize) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.tx = tx;
        this.batchSize = batchSize;
    }

    /** Publishes one batch and returns how many events were sent. */
    public int publishBatch() {
        Integer sent = tx.execute(status -> {
            List<Row> rows = jdbc.query("""
                    select id, aggregate_id, event_type, topic, payload::text as payload
                    from outbox_events
                    where published_at is null
                    order by id
                    limit ?
                    for update skip locked
                    """, (rs, i) -> new Row(rs.getLong("id"), rs.getString("aggregate_id"),
                    rs.getString("event_type"), rs.getString("topic"), rs.getString("payload")), batchSize);
            if (rows.isEmpty()) {
                return 0;
            }
            List<CompletableFuture<?>> futures = new ArrayList<>(rows.size());
            for (Row row : rows) {
                // keyed by aggregate id: all events for one order land on one partition, in order
                var record = new ProducerRecord<>(row.topic(), row.aggregateId(), row.payload());
                record.headers().add(Topics.EVENT_TYPE_HEADER, row.eventType().getBytes(StandardCharsets.UTF_8));
                futures.add(kafka.send(record));
            }
            try {
                CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("Kafka send failed, outbox batch will be retried", e);
            }
            Long[] ids = rows.stream().map(Row::id).toArray(Long[]::new);
            jdbc.update("update outbox_events set published_at = now() where id = any(?)",
                    (Object) ids);
            return rows.size();
        });
        if (sent != null && sent > 0) {
            log.debug("outbox relay published {} events", sent);
        }
        return sent == null ? 0 : sent;
    }

    /** Deletes rows that were published longer ago than the retention window. */
    public int purgePublished(Duration retention) {
        return jdbc.update("delete from outbox_events where published_at < now() - make_interval(secs => ?)",
                (double) retention.toSeconds());
    }

    private record Row(long id, String aggregateId, String eventType, String topic, String payload) {
    }
}
