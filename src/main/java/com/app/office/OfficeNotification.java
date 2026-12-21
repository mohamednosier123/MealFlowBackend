package com.app.office;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Something people should be told about. The notification module turns it into an in-app and push message in each person's language. */
public record OfficeNotification(UUID tenantId, Collection<UUID> recipients, Map<String, String> params, String targetType, String targetId) {}
