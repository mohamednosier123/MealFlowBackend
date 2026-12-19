package com.app.ordering;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code roomUrl} is set for app calls (a call room both sides open); {@code vendorPhone} is what the app dials for normal calls.
 * {@code outcome}, {@code etaMinutes} and {@code note} are what the caller reported after the call.
 */
public record CallView(UUID id, String targetKind, UUID targetId, CallChannel channel, String status, String roomUrl, String vendorPhone,
                       String vendorName, String callerName, String outcome, Integer etaMinutes, String note, Instant createdAt,
                       Instant answeredAt, Instant endedAt) {}
