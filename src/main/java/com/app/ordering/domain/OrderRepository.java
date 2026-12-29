package com.app.ordering.domain;

import com.app.ordering.OrderStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository {
    Order save(Order order);
    Optional<Order> findById(UUID tenantId, UUID orderId);
    Optional<Order> findByIdempotencyKey(UUID tenantId, UUID employeeId, String key);
    List<Order> findByEmployee(UUID tenantId, UUID employeeId, int page, int size);
    List<Order> findAll(UUID tenantId, OrderStatus status, int page, int size);
    List<Order> findAllForVendors(UUID tenantId, OrderStatus status, java.util.Collection<UUID> vendorIds, int page, int size);
}
