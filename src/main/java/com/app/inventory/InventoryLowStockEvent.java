package com.app.inventory;

import java.math.BigDecimal;
import java.util.UUID;

public record InventoryLowStockEvent(UUID tenantId,UUID vendorId,UUID stockItemId,String itemName,String unit,
                                     BigDecimal available,BigDecimal threshold) {}
