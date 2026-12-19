package com.app.inventory.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Reservation(UUID id, UUID orderId, String status, Instant createdAt) {
    public record Line(UUID stockItemId, String itemName, java.math.BigDecimal quantity) {}
    public Reservation transition(String next) {
        if (!status.equals("RESERVED") || !(next.equals("COMMITTED") || next.equals("RELEASED")))
            throw new IllegalStateException("Reservation cannot transition from " + status + " to " + next);
        return new Reservation(id, orderId, next, createdAt);
    }
}
