package io.github.maxmuthee.orderflow.order.order;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class OrderViews {

    private OrderViews() {
    }

    /**
     * @param paymentToken a test token for the simulated payment provider:
     *                     tok_visa succeeds, tok_declined fails. Defaults to tok_visa.
     */
    public record CreateOrder(
            @NotEmpty @Size(max = 20) List<@Valid @NotNull Line> items,
            @Pattern(regexp = "tok_[a-z_]{1,30}", message = "must look like tok_visa") String paymentToken) {

        public record Line(@NotNull UUID productId, @Min(1) @Max(100) int quantity) {
        }
    }

    public record ItemView(UUID productId, String sku, String name, int quantity, long unitPriceCents) {
    }

    public record OrderView(UUID id, UUID customerId, OrderStatus status, long totalCents, String currency,
                            List<ItemView> items, Instant createdAt, Instant updatedAt) {
        public static OrderView of(Order o) {
            return new OrderView(o.getId(), o.getCustomerId(), o.getStatus(), o.getTotalCents(), o.getCurrency(),
                    o.getItems().stream().map(i -> new ItemView(i.getProductId(), i.getSku(), i.getProductName(),
                            i.getQuantity(), i.getUnitPriceCents())).toList(),
                    o.getCreatedAt(), o.getUpdatedAt());
        }
    }

    /** Returned by POST /api/orders; replayed tells the client this Idempotency-Key was seen before. */
    public record Placed(OrderView order, boolean replayed) {
    }

    public record OrderSummary(UUID id, OrderStatus status, long totalCents, String currency, long itemCount,
                               Instant createdAt) {
        /** Matches the JPQL constructor expression, where size() is an int. */
        public OrderSummary(UUID id, OrderStatus status, long totalCents, String currency, int itemCount,
                            Instant createdAt) {
            this(id, status, totalCents, currency, (long) itemCount, createdAt);
        }
    }

    /** nextCursor is null on the last page. */
    public record OrderList(List<OrderSummary> items, String nextCursor) {
    }
}
