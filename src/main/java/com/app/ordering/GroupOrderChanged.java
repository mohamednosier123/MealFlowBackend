package com.app.ordering;

import java.util.List;
import java.util.UUID;

/** Published whenever people, items or status change. Notifications will subscribe to it. */
public record GroupOrderChanged(UUID tenantId, UUID groupOrderId, GroupOrderStatus status, List<UUID> memberIds) {}
