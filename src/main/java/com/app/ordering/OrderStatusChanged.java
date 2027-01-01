package com.app.ordering;

import java.util.UUID;

/**
 * Published on every status change. Notifications and reporting subscribe to it later. The actor is who moved the order,
 * so the person who did it is not told about their own action; a change made by the clock or a job has no actor.
 */
public record OrderStatusChanged(UUID tenantId, UUID orderId, UUID employeeId, OrderStatus status, UUID actorId) {

    public OrderStatusChanged(UUID tenantId, UUID orderId, UUID employeeId, OrderStatus status) {
        this(tenantId, orderId, employeeId, status, null);
    }
}
