package io.github.maxmuthee.orderflow.payment.payment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.github.maxmuthee.orderflow.common.security.JwtRoles;
import io.github.maxmuthee.orderflow.common.web.ApiException;
import io.github.maxmuthee.orderflow.payment.notification.NotificationRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "payments")
@SecurityRequirement(name = "bearer")
class PaymentController {

    private final PaymentRepository payments;
    private final NotificationRepository notifications;

    PaymentController(PaymentRepository payments, NotificationRepository notifications) {
        this.payments = payments;
        this.notifications = notifications;
    }

    @GetMapping("/api/payments/order/{orderId}")
    @Transactional(readOnly = true)
    @Operation(summary = "The payment for an order (owner or admin). 404 until the payment has been processed.")
    PaymentView forOrder(@PathVariable UUID orderId, Authentication auth) {
        Payment p = payments.findByOrderId(orderId)
                .filter(x -> x.getCustomerId().equals(JwtRoles.userId(auth)) || JwtRoles.isAdmin(auth))
                .orElseThrow(() -> ApiException.notFound("Payment"));
        return new PaymentView(p.getId(), p.getOrderId(), p.getStatus(), p.getAmountCents(), p.getCurrency(),
                p.getFailureReason(), p.getCreatedAt(), p.getUpdatedAt());
    }

    @GetMapping("/api/notifications")
    @Transactional(readOnly = true)
    @Operation(summary = "The caller's 50 most recent notifications")
    List<NotificationView> mine(Authentication auth) {
        return notifications.findTop50ByCustomerIdOrderByCreatedAtDesc(JwtRoles.userId(auth)).stream()
                .map(n -> new NotificationView(n.getOrderId(), n.getChannel(), n.getMessage(), n.getCreatedAt()))
                .toList();
    }

    record PaymentView(UUID id, UUID orderId, PaymentStatus status, long amountCents, String currency,
                       String failureReason, Instant createdAt, Instant updatedAt) {
    }

    record NotificationView(UUID orderId, String channel, String message, Instant createdAt) {
    }
}
