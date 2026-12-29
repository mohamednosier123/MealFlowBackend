package com.app.gifts;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Something people should be told about a gift campaign. The notification module turns it into an in-app and push message. */
public record GiftNotification(UUID tenantId, Collection<UUID> recipients, Map<String, String> params, String targetType, String targetId) {}
