package io.github.maxmuthee.orderflow.payment.payment;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import io.github.maxmuthee.orderflow.common.events.OrderCancelledEvent;
import io.github.maxmuthee.orderflow.common.events.OrderCreatedEvent;
import io.github.maxmuthee.orderflow.common.events.Topics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
class OrderEventsHandler {

    private final PaymentService payments;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    OrderEventsHandler(PaymentService payments, JdbcTemplate jdbc, ObjectMapper json) {
        this.payments = payments;
        this.jdbc = jdbc;
        this.json = json;
    }

    @KafkaListener(topics = Topics.ORDER_EVENTS)
    @Transactional
    public void on(ConsumerRecord<String, String> record) {
        Header header = record.headers().lastHeader(Topics.EVENT_TYPE_HEADER);
        String type = header == null ? "" : new String(header.value(), StandardCharsets.UTF_8);
        if (OrderCreatedEvent.TYPE.equals(type)) {
            var event = json.readValue(record.value(), OrderCreatedEvent.class);
            if (firstTime(event.eventId())) {
                payments.charge(event);
            }
        } else if (OrderCancelledEvent.TYPE.equals(type)) {
            var event = json.readValue(record.value(), OrderCancelledEvent.class);
            if (firstTime(event.eventId())) {
                payments.refundIfCharged(event);
            }
        }
    }

    /** At-least-once delivery: remember each event id so a redelivery does nothing. */
    private boolean firstTime(UUID eventId) {
        return jdbc.update("insert into processed_events (event_id) values (?) on conflict do nothing", eventId) == 1;
    }
}
