package io.github.maxmuthee.orderflow.order.order;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.github.maxmuthee.orderflow.common.events.OrderCancelledEvent;
import io.github.maxmuthee.orderflow.common.events.OrderCreatedEvent;
import io.github.maxmuthee.orderflow.common.events.Topics;
import io.github.maxmuthee.orderflow.common.outbox.OutboxWriter;
import io.github.maxmuthee.orderflow.common.web.ApiException;
import io.github.maxmuthee.orderflow.order.order.OrderViews.CreateOrder;
import io.github.maxmuthee.orderflow.order.order.OrderViews.OrderList;
import io.github.maxmuthee.orderflow.order.order.OrderViews.OrderSummary;
import io.github.maxmuthee.orderflow.order.order.OrderViews.OrderView;
import io.github.maxmuthee.orderflow.order.order.OrderViews.Placed;
import io.github.maxmuthee.orderflow.order.product.Product;
import io.github.maxmuthee.orderflow.order.product.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {

    private final OrderRepository orders;
    private final ProductRepository products;
    private final OutboxWriter outbox;

    OrderService(OrderRepository orders, ProductRepository products, OutboxWriter outbox) {
        this.orders = orders;
        this.products = products;
        this.outbox = outbox;
    }

    /**
     * Prices come from the database, never from the client. Stock is taken, the order is
     * saved and OrderCreated goes into the outbox in a single transaction.
     */
    @Transactional
    public Placed place(UUID customerId, String customerEmail, CreateOrder req, String idempotencyKey) {
        if (idempotencyKey != null) {
            Optional<Order> earlier = orders.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey);
            if (earlier.isPresent()) {
                return new Placed(OrderView.of(earlier.get()), true);
            }
        }

        // merge repeated lines for the same product, then sort by id: every order takes row
        // locks in the same sequence, so two concurrent orders cannot deadlock each other
        Map<UUID, Integer> qty = req.items().stream().collect(Collectors.toMap(
                CreateOrder.Line::productId, CreateOrder.Line::quantity, Integer::sum, LinkedHashMap::new));
        List<UUID> ids = qty.keySet().stream().sorted().toList();
        Map<UUID, Product> byId = products.findAllById(ids).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));

        Order order = new Order(customerId, "KES", idempotencyKey);
        for (UUID id : ids) {
            Product p = byId.get(id);
            if (p == null || !p.isActive()) {
                throw ApiException.badRequest("Product " + id + " is not available");
            }
            int n = qty.get(id);
            if (n > 100) {
                throw ApiException.badRequest("At most 100 of one product per order");
            }
            if (products.takeStock(id, n) == 0) {
                throw ApiException.conflict("Not enough stock for " + p.getSku());
            }
            order.addItem(id, p.getSku(), p.getName(), n, p.getPriceCents());
        }
        orders.save(order);

        String token = req.paymentToken() == null ? "tok_visa" : req.paymentToken();
        outbox.append(order.getId(), OrderCreatedEvent.TYPE, Topics.ORDER_EVENTS, new OrderCreatedEvent(
                UUID.randomUUID(), order.getId(), customerId, customerEmail, order.getTotalCents(),
                order.getCurrency(), token,
                order.getItems().stream().map(i -> new OrderCreatedEvent.Line(i.getProductId(), i.getSku(),
                        i.getProductName(), i.getQuantity(), i.getUnitPriceCents())).toList(),
                Instant.now()));
        return new Placed(OrderView.of(order), false);
    }

    @Transactional(readOnly = true)
    public OrderView get(UUID id) {
        return orders.findWithItemsById(id).map(OrderView::of).orElseThrow(() -> ApiException.notFound("Order"));
    }

    @Transactional(readOnly = true)
    public OrderList listMine(UUID customerId, String cursor, int limit) {
        // no cursor = start above the newest possible row
        OrderCursor from = cursor == null ? new OrderCursor(Instant.parse("9999-12-31T00:00:00Z"),
                new UUID(-1L, -1L)) : OrderCursor.decode(cursor);
        // fetch one extra row to learn whether another page exists
        var rows = orders.findPageAfter(customerId, from.createdAt(), from.id(), limit + 1);
        boolean more = rows.size() > limit;
        List<OrderSummary> page = rows.stream().limit(limit).map(r -> new OrderSummary(r.getId(),
                OrderStatus.valueOf(r.getStatus()), r.getTotalCents(), r.getCurrency(), r.getItemCount(),
                r.getCreatedAt())).toList();
        String next = more ? new OrderCursor(page.getLast().createdAt(), page.getLast().id()).encode() : null;
        return new OrderList(page, next);
    }

    /** Only unpaid orders can be cancelled. Stock goes back and payment-service is told. */
    @Transactional
    public OrderView cancel(UUID orderId, UUID callerId, boolean admin) {
        Order order = orders.findWithItemsById(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        if (!order.getCustomerId().equals(callerId) && !admin) {
            throw ApiException.notFound("Order");
        }
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            throw ApiException.conflict("Only orders awaiting payment can be cancelled; this one is "
                    + order.getStatus());
        }
        order.moveTo(OrderStatus.CANCELLED);
        restock(order);
        outbox.append(order.getId(), OrderCancelledEvent.TYPE, Topics.ORDER_EVENTS,
                new OrderCancelledEvent(UUID.randomUUID(), order.getId(), order.getCustomerId(), Instant.now()));
        return OrderView.of(order);
    }

    void restock(Order order) {
        order.getItems().stream()
                .sorted((a, b) -> a.getProductId().compareTo(b.getProductId()))
                .forEach(i -> products.returnStock(i.getProductId(), i.getQuantity()));
    }
}
