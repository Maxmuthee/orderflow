package io.github.maxmuthee.orderflow.payment.notification;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    List<Notification> findTop50ByCustomerIdOrderByCreatedAtDesc(UUID customerId);
}
