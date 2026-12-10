package io.github.maxmuthee.orderflow.order.order;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    /** Loads the items in the same query instead of one extra query per order. */
    @EntityGraph(attributePaths = "items")
    Optional<Order> findWithItemsById(UUID id);

    @EntityGraph(attributePaths = "items")
    Optional<Order> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    /**
     * Keyset pagination. The row comparison (created_at, id) < (:at, :id) lets Postgres
     * seek straight into orders_customer_created_idx, so page 500 costs the same as page 1.
     */
    @Query(value = """
            select o.id, o.status, o.total_cents as totalCents, o.currency, o.created_at as createdAt,
                   (select count(*) from order_items i where i.order_id = o.id) as itemCount
            from orders o
            where o.customer_id = :customerId
              and (o.created_at, o.id) < (:at, :id)
            order by o.created_at desc, o.id desc
            limit :limit
            """, nativeQuery = true)
    List<OrderSummaryRow> findPageAfter(UUID customerId, Instant at, UUID id, int limit);

    /** Offset paging for the admin screen, which needs page numbers and a total count. */
    @Query(value = """
            select new io.github.maxmuthee.orderflow.order.order.OrderViews$OrderSummary(
                o.id, o.status, o.totalCents, o.currency, size(o.items), o.createdAt)
            from Order o
            where (:status is null or o.status = :status)
            order by o.createdAt desc
            """, countQuery = "select count(o) from Order o where (:status is null or o.status = :status)")
    Page<OrderViews.OrderSummary> findSummaries(OrderStatus status, Pageable pageable);

    interface OrderSummaryRow {
        UUID getId();
        String getStatus();
        long getTotalCents();
        String getCurrency();
        Instant getCreatedAt();
        long getItemCount();
    }
}
