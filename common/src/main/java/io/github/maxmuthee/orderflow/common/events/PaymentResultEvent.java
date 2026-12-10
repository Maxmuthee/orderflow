package io.github.maxmuthee.orderflow.common.events;

import java.time.Instant;
import java.util.UUID;

/** Published by payment-service once it has charged (or failed to charge) an order. */
public record PaymentResultEvent(
        UUID eventId,
        UUID orderId,
        UUID customerId,
        UUID paymentId,
        Status status,
        String failureReason,
        long amountCents,
        String currency,
        Instant occurredAt) {

    public static final String TYPE = "PaymentResult";

    public enum Status { SUCCEEDED, FAILED }
}
