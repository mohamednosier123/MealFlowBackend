package com.app.inventory.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record StockMovement(UUID id, UUID stockItemId, String movementType, BigDecimal quantity,
                            BigDecimal balanceAfter, String reason, String idempotencyKey, Instant createdAt) {}
