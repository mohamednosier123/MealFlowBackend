package com.app.inventory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record StockReservationView(UUID id, UUID orderId, String status, List<Line> lines, Instant createdAt) {
    public record Line(UUID stockItemId, String itemName, java.math.BigDecimal quantity) {}
}
