package com.app.gifts;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** A campaign message. The actor travels with it so the person who caused it is not told about their own action. */
public record GiftNotification(UUID tenantId, Collection<UUID> recipients, Map<String, String> params, String targetType,
                               String targetId, UUID actorId) {

    public GiftNotification(UUID tenantId, Collection<UUID> recipients, Map<String, String> params, String targetType, String targetId) {
        this(tenantId, recipients, params, targetType, targetId, null);
    }
}
