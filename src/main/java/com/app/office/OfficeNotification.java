package com.app.office;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Something people should be told about. The notification module turns it into an in-app and push message in each
 * person's language. The type is the event's own name (ORDER_STATUS for an order's state), so a restaurant order reads
 * the same wherever it was placed, and an office-only message stays OFFICE_UPDATE. The actor is who caused it, so the
 * module can leave that person out of the recipients.
 */
public record OfficeNotification(UUID tenantId, Collection<UUID> recipients, Map<String, String> params, String targetType,
                                 String targetId, String type, UUID actorId) {

    /** Office-only wording: the text is written in both languages at the call site. */
    public OfficeNotification(UUID tenantId, Collection<UUID> recipients, Map<String, String> params, String targetType, String targetId) {
        this(tenantId, recipients, params, targetType, targetId, "OFFICE_UPDATE", null);
    }

    public OfficeNotification(UUID tenantId, Collection<UUID> recipients, Map<String, String> params, String targetType, String targetId, String type) {
        this(tenantId, recipients, params, targetType, targetId, type, null);
    }
}
