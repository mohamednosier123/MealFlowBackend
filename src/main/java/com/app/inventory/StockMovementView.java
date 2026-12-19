package com.app.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record StockMovementView(UUID id, UUID stockItemId, String movementType, BigDecimal quantity,
                                BigDecimal balanceAfter, String reason, String idempotencyKey, Instant createdAt) {}
