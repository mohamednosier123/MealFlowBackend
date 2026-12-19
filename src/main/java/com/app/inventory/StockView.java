package com.app.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record StockView(UUID id, UUID vendorId, UUID menuItemId, String sku, String name,
                        String unit, BigDecimal onHand, BigDecimal reserved, BigDecimal available,
                        BigDecimal lowStockThreshold, StockStatus status, Instant updatedAt) {}
