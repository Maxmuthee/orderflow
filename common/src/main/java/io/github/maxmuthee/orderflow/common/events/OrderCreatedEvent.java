package io.github.maxmuthee.orderflow.common.events;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Published by order-service when a customer places an order.
 * The payment token is a test token ("tok_visa", "tok_declined"), never real card data.
 */
public record OrderCreatedEvent(
        UUID eventId,
        UUID orderId,
        UUID customerId,
        String customerEmail,
        long totalCents,
        String currency,
        String paymentToken,
        List<Line> items,
        Instant occurredAt) {

    public static final String TYPE = "OrderCreated";

    public record Line(UUID productId, String sku, String name, int quantity, long unitPriceCents) {
    }
}
