package io.github.maxmuthee.orderflow.common.outbox;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes an event to the outbox_events table inside the caller's transaction.
 * The business row and the event commit together or not at all, so an event is
 * never lost and never sent for a change that rolled back.
 */
public class OutboxWriter {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public OutboxWriter(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID aggregateId, String eventType, String topic, Object payload) {
        jdbc.update("""
                insert into outbox_events (aggregate_id, event_type, topic, payload)
                values (?, ?, ?, ?::jsonb)
                """, aggregateId, eventType, topic, json.writeValueAsString(payload));
    }
}
