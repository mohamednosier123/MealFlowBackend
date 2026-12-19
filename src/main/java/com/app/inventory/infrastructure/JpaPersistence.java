package com.app.inventory.infrastructure;

import com.app.inventory.domain.Reservation;
import com.app.inventory.domain.StockItem;
import com.app.inventory.domain.StockMovement;
import com.app.inventory.domain.StockRepository;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "inventory", name = "stock_items")
class StockItemEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "vendor_id", nullable = false) UUID vendorId;
    @Column(name = "menu_item_id") UUID menuItemId;
    String sku;
    @Column(nullable = false) String name;
    @Column(nullable = false) String unit;
    @Column(name = "on_hand", nullable = false) BigDecimal onHand;
    @Column(nullable = false) BigDecimal reserved;
    @Column(name = "low_stock_threshold", nullable = false) BigDecimal lowStockThreshold;
    @Column(nullable = false) boolean active;
    @Column(name = "updated_at", nullable = false) Instant updatedAt;
    protected StockItemEntity() {}
    static StockItemEntity from(UUID tenant, StockItem x) {
        var e = new StockItemEntity(); e.id=x.id(); e.tenantId=tenant; e.vendorId=x.vendorId(); e.menuItemId=x.menuItemId();
        e.sku=x.sku(); e.name=x.name(); e.unit=x.unit(); e.onHand=x.onHand(); e.reserved=x.reserved();
        e.lowStockThreshold=x.lowStockThreshold(); e.active=x.active(); e.updatedAt=x.updatedAt(); return e;
    }
    StockItem toDomain() { return new StockItem(id,vendorId,menuItemId,sku,name,unit,onHand,reserved,lowStockThreshold,active,updatedAt); }
}

@Entity
@Table(schema = "inventory", name = "stock_movements")
class StockMovementEntity {
    @Id UUID id;
    @Column(name="tenant_id", nullable=false) UUID tenantId;
    @Column(name="stock_item_id", nullable=false) UUID stockItemId;
    @Column(name="movement_type", nullable=false) String movementType;
    @Column(nullable=false) BigDecimal quantity;
    @Column(name="balance_after", nullable=false) BigDecimal balanceAfter;
    String reason;
    @Column(name="idempotency_key", nullable=false) String idempotencyKey;
    @Column(name="created_at", nullable=false) Instant createdAt;
    protected StockMovementEntity() {}
    StockMovement toDomain() { return new StockMovement(id, stockItemId, movementType, quantity, balanceAfter, reason, idempotencyKey, createdAt); }
}

@Entity
@Table(schema = "inventory", name = "reservations")
class ReservationEntity {
    @Id UUID id;
    @Column(name="tenant_id", nullable=false) UUID tenantId;
    @Column(name="order_id", nullable=false) UUID orderId;
    @Column(nullable=false) String status;
    @Column(name="created_at", nullable=false) Instant createdAt;
    protected ReservationEntity() {}
    static ReservationEntity from(UUID tenant, Reservation r) { var e=new ReservationEntity(); e.id=r.id(); e.tenantId=tenant; e.orderId=r.orderId(); e.status=r.status(); e.createdAt=r.createdAt(); return e; }
    Reservation toDomain() { return new Reservation(id,orderId,status,createdAt); }
}

@Entity
@Table(schema = "inventory", name = "reservation_lines")
class ReservationLineEntity {
    @Id UUID id;
    @Column(name="tenant_id", nullable=false) UUID tenantId;
    @Column(name="reservation_id", nullable=false) UUID reservationId;
    @Column(name="stock_item_id", nullable=false) UUID stockItemId;
    @Column(name="item_name", nullable=false) String itemName;
    @Column(nullable=false) BigDecimal quantity;
    protected ReservationLineEntity() {}
}

interface SpringStockItems extends JpaRepository<StockItemEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StockItemEntity s where s.tenantId=:tenant and s.id=:id")
    Optional<StockItemEntity> findLocked(@Param("tenant") UUID tenant, @Param("id") UUID id);
    Optional<StockItemEntity> findByTenantIdAndId(UUID tenant, UUID id);
    Optional<StockItemEntity> findByTenantIdAndVendorIdAndMenuItemId(UUID tenant, UUID vendor, UUID menuItem);
    List<StockItemEntity> findAllByTenantIdAndVendorIdOrderByNameAsc(UUID tenant, UUID vendor);
}
interface SpringStockMovements extends JpaRepository<StockMovementEntity, UUID> {
    boolean existsByTenantIdAndIdempotencyKey(UUID tenant, String key);
    List<StockMovementEntity> findAllByTenantIdAndStockItemIdOrderByCreatedAtDesc(UUID tenant, UUID stockItemId);
}
interface SpringReservations extends JpaRepository<ReservationEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ReservationEntity r where r.tenantId=:tenant and r.id=:id")
    Optional<ReservationEntity> findLocked(@Param("tenant") UUID tenant, @Param("id") UUID id);
    Optional<ReservationEntity> findByTenantIdAndId(UUID tenant, UUID id);
    Optional<ReservationEntity> findByTenantIdAndOrderId(UUID tenant, UUID orderId);
}
interface SpringReservationLines extends JpaRepository<ReservationLineEntity, UUID> {
    List<ReservationLineEntity> findAllByTenantIdAndReservationId(UUID tenant, UUID reservationId);
}

@Repository
class JpaStockRepository implements StockRepository {
    private final SpringStockItems items; private final SpringStockMovements movements;
    private final SpringReservations reservations; private final SpringReservationLines lines;
    JpaStockRepository(SpringStockItems items, SpringStockMovements movements, SpringReservations reservations, SpringReservationLines lines) {
        this.items=items; this.movements=movements; this.reservations=reservations; this.lines=lines;
    }
    public StockItem save(UUID t, StockItem x) { return items.save(StockItemEntity.from(t,x)).toDomain(); }
    public Optional<StockItem> find(UUID t, UUID id, boolean lock) { return (lock?items.findLocked(t,id):items.findByTenantIdAndId(t,id)).map(StockItemEntity::toDomain); }
    public Optional<StockItem> findByVendorAndMenuItem(UUID t, UUID v, UUID m) { return items.findByTenantIdAndVendorIdAndMenuItemId(t,v,m).map(StockItemEntity::toDomain); }
    public List<StockItem> findByVendor(UUID t, UUID v) { return items.findAllByTenantIdAndVendorIdOrderByNameAsc(t,v).stream().map(StockItemEntity::toDomain).toList(); }
    public boolean movementExists(UUID t, String key) { return movements.existsByTenantIdAndIdempotencyKey(t,key); }
    public List<StockMovement> movements(UUID t, UUID stockId) { return movements.findAllByTenantIdAndStockItemIdOrderByCreatedAtDesc(t,stockId).stream().map(StockMovementEntity::toDomain).toList(); }
    public UUID saveMovement(UUID t, UUID stock, String type, BigDecimal quantity, BigDecimal balance, String reason, String key) {
        var e=new StockMovementEntity(); e.id=UUID.randomUUID(); e.tenantId=t; e.stockItemId=stock; e.movementType=type;
        e.quantity=quantity; e.balanceAfter=balance; e.reason=reason; e.idempotencyKey=key; e.createdAt=Instant.now(); movements.save(e); return e.id;
    }
    public Optional<Reservation> findReservation(UUID t, UUID id, boolean lock) { return (lock?reservations.findLocked(t,id):reservations.findByTenantIdAndId(t,id)).map(ReservationEntity::toDomain); }
    public Optional<Reservation> findReservationByOrder(UUID t, UUID order) { return reservations.findByTenantIdAndOrderId(t,order).map(ReservationEntity::toDomain); }
    public Reservation saveReservation(UUID t, Reservation r) { return reservations.save(ReservationEntity.from(t,r)).toDomain(); }
    public void saveReservationLines(UUID t, UUID reservation, List<Reservation.Line> values) {
        for (var x:values) { var e=new ReservationLineEntity(); e.id=UUID.randomUUID(); e.tenantId=t; e.reservationId=reservation; e.stockItemId=x.stockItemId(); e.itemName=x.itemName(); e.quantity=x.quantity(); lines.save(e); }
    }
    public List<Reservation.Line> reservationLines(UUID t, UUID reservation) {
        return lines.findAllByTenantIdAndReservationId(t,reservation).stream().map(x->new Reservation.Line(x.stockItemId,x.itemName,x.quantity)).toList();
    }
}
