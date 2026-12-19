package com.app.ordering.domain;

import com.app.ordering.CallChannel;
import java.time.Instant;
import java.util.UUID;

public record OrderCall(UUID id, UUID tenantId, String targetKind, UUID targetId, UUID vendorId, String vendorName, UUID callerId, CallChannel channel,
                        String status, String roomUrl, String outcome, Integer etaMinutes, String note, Instant createdAt, Instant answeredAt, Instant endedAt) {

    public OrderCall withStatus(String s, Instant answered, Instant ended) {
        return new OrderCall(id, tenantId, targetKind, targetId, vendorId, vendorName, callerId, channel, s, roomUrl, outcome, etaMinutes, note, createdAt,
                answered == null ? answeredAt : answered, ended == null ? endedAt : ended);
    }

    public OrderCall withOutcome(String o, Integer eta, String n) {
        return new OrderCall(id, tenantId, targetKind, targetId, vendorId, vendorName, callerId, channel, status, roomUrl, o, eta, n, createdAt, answeredAt, endedAt);
    }
}
