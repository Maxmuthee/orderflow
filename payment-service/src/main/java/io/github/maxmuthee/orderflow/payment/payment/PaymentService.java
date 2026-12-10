package io.github.maxmuthee.orderflow.payment.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import io.github.maxmuthee.orderflow.common.events.OrderCancelledEvent;
import io.github.maxmuthee.orderflow.common.events.OrderCreatedEvent;
import io.github.maxmuthee.orderflow.common.events.PaymentResultEvent;
import io.github.maxmuthee.orderflow.common.events.Topics;
import io.github.maxmuthee.orderflow.common.outbox.OutboxWriter;
import io.github.maxmuthee.orderflow.payment.notification.Notification;
import io.github.maxmuthee.orderflow.payment.notification.NotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository payments;
    private final NotificationRepository notifications;
    private final SimulatedProvider provider;
    private final OutboxWriter outbox;

    PaymentService(PaymentRepository payments, NotificationRepository notifications, SimulatedProvider provider,
                   OutboxWriter outbox) {
        this.payments = payments;
        this.notifications = notifications;
        this.provider = provider;
        this.outbox = outbox;
    }

    /** Charges once per order; the payment row, the notification and the result event commit together. */
    @Transactional
    public void charge(OrderCreatedEvent order) {
        if (payments.findByOrderId(order.orderId()).isPresent()) {
            log.info("order {} already charged, skipping", order.orderId());
            return;
        }
        var outcome = provider.charge(order.paymentToken(), order.totalCents());
        var status = outcome.succeeded() ? PaymentStatus.SUCCEEDED : PaymentStatus.FAILED;
        Payment payment = payments.save(new Payment(order.orderId(), order.customerId(), order.totalCents(),
                order.currency(), status, outcome.failureReason()));

        String amount = money(order.currency(), order.totalCents());
        String ref = shortRef(order.orderId());
        notify(order.customerId(), order.orderId(), order.customerEmail(), outcome.succeeded()
                ? "Payment of " + amount + " received for order " + ref + ". Thank you!"
                : "Payment of " + amount + " for order " + ref + " was declined (" + outcome.failureReason()
                        + "). Your order was not placed.");
        publish(payment, outcome.succeeded() ? PaymentResultEvent.Status.SUCCEEDED : PaymentResultEvent.Status.FAILED);
        log.info("order {} charged: {} {}", order.orderId(), status, outcome.failureReason() == null ? ""
                : outcome.failureReason());
    }

    /**
     * Compensation: the customer cancelled, but the charge may already have gone through
     * (both events sit on one partition, so the charge is always handled first). Refund it.
     */
    @Transactional
    public void refundIfCharged(OrderCancelledEvent cancelled) {
        payments.findByOrderId(cancelled.orderId())
                .filter(p -> p.getStatus() == PaymentStatus.SUCCEEDED)
                .ifPresent(p -> {
                    p.refund();
                    notify(p.getCustomerId(), p.getOrderId(), null, "Order " + shortRef(p.getOrderId())
                            + " was cancelled. " + money(p.getCurrency(), p.getAmountCents()) + " has been refunded.");
                    publish(p, PaymentResultEvent.Status.REFUNDED);
                    log.info("order {} cancelled after payment, refunded", p.getOrderId());
                });
    }

    void notify(UUID customerId, UUID orderId, String email, String message) {
        notifications.save(new Notification(customerId, orderId, "EMAIL", email, message));
        log.info("notify {}: {}", email, message);
    }

    void publish(Payment p, PaymentResultEvent.Status status) {
        outbox.append(p.getOrderId(), PaymentResultEvent.TYPE, Topics.PAYMENT_EVENTS, new PaymentResultEvent(
                UUID.randomUUID(), p.getOrderId(), p.getCustomerId(), p.getId(), status, p.getFailureReason(),
                p.getAmountCents(), p.getCurrency(), Instant.now()));
    }

    static String money(String currency, long cents) {
        return currency + " " + String.format("%,.2f", BigDecimal.valueOf(cents, 2));
    }

    static String shortRef(UUID orderId) {
        return "#" + orderId.toString().substring(0, 8).toUpperCase();
    }
}
