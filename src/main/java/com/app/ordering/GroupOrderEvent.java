package com.app.ordering;

import java.util.List;
import java.util.UUID;

/**
 * Published for every noteworthy thing in a shared order. The notification module turns it into in-app and push notifications for
 * {@code recipients}, and for the vendor's managers when {@code notifyVendors} is set. {@code detail} is a short summary (items or text).
 */
public record GroupOrderEvent(UUID tenantId, UUID groupOrderId, Type type, UUID actorId, String actorName, String title, String vendorName,
                              GroupOrderStatus status, List<UUID> recipients, boolean notifyVendors, String detail) {

    public enum Type { INVITED, JOINED, ITEMS_CHANGED, CONFIRMED, STATUS, NUDGE, MESSAGE }
}
