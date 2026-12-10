package io.github.maxmuthee.orderflow.order.order;

import java.nio.charset.StandardCharsets;

import io.github.maxmuthee.orderflow.common.events.PaymentResultEvent;
import io.github.maxmuthee.orderflow.common.events.Topics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Moves an order to PAID or PAYMENT_FAILED when payment-service reports back. */
@Component
class PaymentResultHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentResultHandler.class);

    private final OrderRepository orders;
    private final OrderService orderService;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    PaymentResultHandler(OrderRepository orders, OrderService orderService, JdbcTemplate jdbc, ObjectMapper json) {
        this.orders = orders;
        this.orderService = orderService;
        this.jdbc = jdbc;
        this.json = json;
    }

    @KafkaListener(topics = Topics.PAYMENT_EVENTS)
    @Transactional
    public void on(ConsumerRecord<String, String> record) {
        Header type = record.headers().lastHeader(Topics.EVENT_TYPE_HEADER);
        if (type == null || !PaymentResultEvent.TYPE.equals(new String(type.value(), StandardCharsets.UTF_8))) {
            return;
        }
        apply(json.readValue(record.value(), PaymentResultEvent.class));
    }

    void apply(PaymentResultEvent event) {
        // Kafka delivers at least once; the primary key turns a redelivery into a no-op
        int fresh = jdbc.update("insert into processed_events (event_id) values (?) on conflict do nothing",
                event.eventId());
        if (fresh == 0) {
            log.debug("skipping duplicate event {}", event.eventId());
            return;
        }
        Order order = orders.findWithItemsById(event.orderId()).orElse(null);
        if (order == null) {
            log.warn("payment result for unknown order {}", event.orderId());
            return;
        }
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            // e.g. the customer cancelled first; payment-service refunds in that case
            log.info("order {} is {}, ignoring payment {}", order.getId(), order.getStatus(), event.status());
            return;
        }
        switch (event.status()) {
            case SUCCEEDED -> order.moveTo(OrderStatus.PAID);
            case FAILED -> {
                order.moveTo(OrderStatus.PAYMENT_FAILED);
                orderService.restock(order);
            }
            case REFUNDED -> log.info("refund noted for order {}", order.getId());
        }
        log.info("order {} -> {}", order.getId(), order.getStatus());
    }
}
