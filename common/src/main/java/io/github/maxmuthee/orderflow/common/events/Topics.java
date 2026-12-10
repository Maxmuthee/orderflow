package io.github.maxmuthee.orderflow.common.events;

/** Kafka topic names shared by producers and consumers. */
public final class Topics {
    public static final String ORDERS_CREATED = "orders.created";
    public static final String PAYMENTS_RESULTS = "payments.results";

    private Topics() {
    }
}
