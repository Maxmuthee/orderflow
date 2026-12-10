package io.github.maxmuthee.orderflow.order.order;

/** PENDING_PAYMENT -> PAID | PAYMENT_FAILED, or PENDING_PAYMENT -> CANCELLED by the customer. */
public enum OrderStatus { PENDING_PAYMENT, PAID, PAYMENT_FAILED, CANCELLED }
