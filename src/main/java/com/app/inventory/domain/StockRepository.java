package com.app.inventory.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StockRepository {
    StockItem save(UUID tenantId, StockItem item);
    Optional<StockItem> find(UUID tenantId, UUID id, boolean lock);
    Optional<StockItem> findByVendorAndMenuItem(UUID tenantId, UUID vendorId, UUID menuItemId);
    List<StockItem> findByVendor(UUID tenantId, UUID vendorId);
    boolean movementExists(UUID tenantId, String key);
    List<StockMovement> movements(UUID tenantId, UUID stockItemId);
    UUID saveMovement(UUID tenantId, UUID stockId, String type, java.math.BigDecimal quantity,
                      java.math.BigDecimal balance, String reason, String key);
    Optional<Reservation> findReservation(UUID tenantId, UUID id, boolean lock);
    Optional<Reservation> findReservationByOrder(UUID tenantId, UUID orderId);
    Reservation saveReservation(UUID tenantId, Reservation reservation);
    void saveReservationLines(UUID tenantId, UUID reservationId, List<Reservation.Line> lines);
    List<Reservation.Line> reservationLines(UUID tenantId, UUID reservationId);
}
