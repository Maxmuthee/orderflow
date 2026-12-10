package io.github.maxmuthee.orderflow.order.order;

import io.github.maxmuthee.orderflow.order.order.OrderViews.OrderSummary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PagedModel;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "admin")
@SecurityRequirement(name = "bearer")
class AdminOrderController {

    private final OrderRepository orders;

    AdminOrderController(OrderRepository orders) {
        this.orders = orders;
    }

    @GetMapping("/api/admin/orders")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    @Operation(summary = "All orders, newest first, optionally filtered by status (admin)")
    PagedModel<OrderSummary> list(@RequestParam(required = false) OrderStatus status,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size) {
        return new PagedModel<>(orders.findSummaries(status, PageRequest.of(Math.max(page, 0),
                Math.clamp(size, 1, 100))));
    }
}
