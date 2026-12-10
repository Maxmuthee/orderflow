package io.github.maxmuthee.orderflow.common.events;

/**
 * Kafka topic names shared by producers and consumers. Each topic carries every event
 * type for one aggregate, keyed by its id, so events for one order arrive in order.
 * The event type travels in the {@link #EVENT_TYPE_HEADER} header.
 */
public final class Topics {
    public static final String ORDER_EVENTS = "orders.events";
    public static final String PAYMENT_EVENTS = "payments.events";
    public static final String EVENT_TYPE_HEADER = "event-type";
    public static final String DLT_SUFFIX = ".dlt";
    /**
     * Every service declares every topic it touches with this count, so whichever starts
     * first creates them correctly and no consumer ever subscribes to a missing topic.
     */
    public static final int PARTITIONS = 3;

    private Topics() {
    }
}
