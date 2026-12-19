package com.app.inventory.domain;

import com.app.shared.ConflictException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record StockItem(UUID id, UUID vendorId, UUID menuItemId, String sku, String name, String unit,
                        BigDecimal onHand, BigDecimal reserved, BigDecimal lowStockThreshold,
                        boolean active, Instant updatedAt) {
    public StockItem {
        if (id == null || vendorId == null || name == null || name.isBlank() || unit == null || unit.isBlank())
            throw new IllegalArgumentException("Stock item identity, name and unit are required");
        if (onHand == null || reserved == null || lowStockThreshold == null || onHand.signum() < 0 || reserved.signum() < 0 || lowStockThreshold.signum() < 0)
            throw new IllegalArgumentException("Stock quantities cannot be negative");
        if (reserved.compareTo(onHand) > 0) throw new IllegalArgumentException("Reserved stock cannot exceed on-hand stock");
    }
    public BigDecimal available() { return onHand.subtract(reserved); }
    public StockItem adjust(BigDecimal delta) {
        BigDecimal next = onHand.add(delta);
        if (next.signum() < 0 || next.compareTo(reserved) < 0) throw new ConflictException("Adjustment would make available stock negative");
        return new StockItem(id, vendorId, menuItemId, sku, name, unit, next, reserved, lowStockThreshold, active, Instant.now());
    }
    public StockItem reserve(BigDecimal quantity) {
        if (quantity == null || quantity.signum() <= 0) throw new IllegalArgumentException("Reservation quantity must be positive");
        if (!active || available().compareTo(quantity) < 0) throw new ConflictException("Insufficient available stock for " + name);
        return new StockItem(id, vendorId, menuItemId, sku, name, unit, onHand, reserved.add(quantity), lowStockThreshold, active, Instant.now());
    }
    public StockItem release(BigDecimal quantity, boolean consume) {
        if (quantity == null || quantity.signum() <= 0 || reserved.compareTo(quantity) < 0) throw new ConflictException("Invalid stock reservation release");
        return new StockItem(id, vendorId, menuItemId, sku, name, unit, consume ? onHand.subtract(quantity) : onHand,
                reserved.subtract(quantity), lowStockThreshold, active, Instant.now());
    }
}
