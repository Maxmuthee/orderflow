package io.github.maxmuthee.orderflow.order.order;

import java.util.UUID;

import io.github.maxmuthee.orderflow.common.security.JwtRoles;
import io.github.maxmuthee.orderflow.common.web.ApiException;
import io.github.maxmuthee.orderflow.order.order.OrderViews.CreateOrder;
import io.github.maxmuthee.orderflow.order.order.OrderViews.OrderList;
import io.github.maxmuthee.orderflow.order.order.OrderViews.OrderView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "orders")
@SecurityRequirement(name = "bearer")
class OrderController {

    private final OrderService orders;

    OrderController(OrderService orders) {
        this.orders = orders;
    }

    @PostMapping
    @Operation(summary = "Place an order. Send an Idempotency-Key header to make retries safe.")
    ResponseEntity<OrderView> place(@Valid @RequestBody CreateOrder req,
                                    @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                    Authentication auth) {
        if (idempotencyKey != null && (idempotencyKey.isBlank() || idempotencyKey.length() > 80)) {
            throw ApiException.badRequest("Idempotency-Key must be 1 to 80 characters");
        }
        var placed = orders.place(JwtRoles.userId(auth), JwtRoles.email(auth), req, idempotencyKey);
        return ResponseEntity.status(placed.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(placed.order());
    }

    @GetMapping
    @Operation(summary = "The caller's orders, newest first. Pass nextCursor back as cursor for the next page.")
    OrderList mine(@RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit,
                   Authentication auth) {
        return orders.listMine(JwtRoles.userId(auth), cursor, Math.clamp(limit, 1, 100));
    }

    @GetMapping("/{id}")
    @Operation(summary = "One order with its items (owner or admin)")
    OrderView get(@PathVariable UUID id, Authentication auth) {
        OrderView order = orders.get(id);
        if (!order.customerId().equals(JwtRoles.userId(auth)) && !JwtRoles.isAdmin(auth)) {
            // 404, not 403: do not confirm that someone else's order id exists
            throw ApiException.notFound("Order");
        }
        return order;
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel an order that is still awaiting payment")
    OrderView cancel(@PathVariable UUID id, Authentication auth) {
        return orders.cancel(id, JwtRoles.userId(auth), JwtRoles.isAdmin(auth));
    }
}
