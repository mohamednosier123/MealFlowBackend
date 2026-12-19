package com.app.ordering;

import java.util.List;
import java.util.UUID;

/** RINGING: an app call reached the vendor. OUTCOME: the caller reported what the vendor said; {@code recipients} are the other people on the order. */
public record OrderCallEvent(UUID tenantId, UUID callId, Type type, String targetKind, UUID targetId, UUID callerId, String callerName,
                             String vendorName, String outcome, Integer etaMinutes, List<UUID> recipients) {
    public enum Type { RINGING, OUTCOME }
}
