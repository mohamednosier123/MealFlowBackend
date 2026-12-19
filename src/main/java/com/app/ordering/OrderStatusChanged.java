package com.app.ordering;

import java.util.UUID;

/** Published on every status change. Notifications and reporting subscribe to it later. */
public record OrderStatusChanged(UUID tenantId, UUID orderId, UUID employeeId, OrderStatus status) {}
