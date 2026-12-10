package io.github.maxmuthee.orderflow.common.events;

import java.time.Instant;
import java.util.UUID;

/** Published when a customer cancels an order that has not been paid for yet. */
public record OrderCancelledEvent(UUID eventId, UUID orderId, UUID customerId, Instant occurredAt) {

    public static final String TYPE = "OrderCancelled";
}
