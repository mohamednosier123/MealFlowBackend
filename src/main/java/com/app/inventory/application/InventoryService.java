package com.app.inventory.application;

import com.app.inventory.StockMovementView;
import com.app.inventory.StockReservationView;
import com.app.inventory.StockStatus;
import com.app.inventory.StockView;
import com.app.inventory.InventoryLowStockEvent;
import org.springframework.context.ApplicationEventPublisher;
import com.app.inventory.domain.Reservation;
import com.app.inventory.domain.StockItem;
import com.app.inventory.domain.StockMovement;
import com.app.inventory.domain.StockRepository;
import com.app.vendor.VendorApi;
import com.app.ordering.OrderView;
import com.app.ordering.OrderStatus;
import com.app.shared.ConflictException;
import com.app.shared.NotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class InventoryService {
    private final StockRepository repository;
    private final VendorApi vendors;
    private final ApplicationEventPublisher events;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    public InventoryService(StockRepository repository, VendorApi vendors) { this(repository,vendors,null,null); }
    public InventoryService(StockRepository repository, VendorApi vendors,ApplicationEventPublisher events) { this(repository,vendors,events,null); }
    @org.springframework.beans.factory.annotation.Autowired
    public InventoryService(StockRepository repository, VendorApi vendors,ApplicationEventPublisher events,
                            org.springframework.jdbc.core.JdbcTemplate db) {
        this.repository = repository; this.vendors = vendors; this.events=events; this.db=db;
    }

    public StockView create(UUID tenant, UUID vendor, UUID menuItem, String sku, String name, String unit,
                            BigDecimal opening, BigDecimal threshold) {
        if(menuItem==null) return createIngredient(tenant,vendor,sku,name,unit,opening,threshold);
        vendors.priceItems(tenant, vendor, List.of(menuItem));
        if (repository.findByVendorAndMenuItem(tenant, vendor, menuItem).isPresent())
            throw new ConflictException("Inventory is already configured for this menu item");
        return persistStock(tenant,vendor,menuItem,sku,name,unit,opening,threshold);
    }

    public StockView createIngredient(UUID tenant,UUID vendor,String sku,String name,String unit,BigDecimal opening,BigDecimal threshold){
        return persistStock(tenant,vendor,null,sku,name,unit,opening,threshold);
    }

    private StockView persistStock(UUID tenant,UUID vendor,UUID menuItem,String sku,String name,String unit,BigDecimal opening,BigDecimal threshold){
        StockItem item = new StockItem(UUID.randomUUID(), vendor, menuItem, sku, name.trim(), unit.trim(),
                opening, BigDecimal.ZERO, threshold == null ? BigDecimal.ZERO : threshold, true, Instant.now());
        StockItem saved = repository.save(tenant, item);
        repository.saveMovement(tenant, saved.id(), "OPENING", opening, opening, "Opening stock", "opening:" + saved.id());
        notifyIfLow(tenant,saved);
        return view(saved);
    }

    @Transactional(readOnly = true)
    public List<StockView> list(UUID tenant, UUID vendor) { return repository.findByVendor(tenant, vendor).stream().map(this::view).toList(); }

    @Transactional(readOnly = true)
    public List<StockMovementView> movements(UUID tenant, UUID stockId) {
        repository.find(tenant, stockId, false).orElseThrow(() -> new NotFoundException("Stock item not found"));
        return repository.movements(tenant, stockId).stream().map(x -> new StockMovementView(x.id(), x.stockItemId(), x.movementType(),
                x.quantity(), x.balanceAfter(), x.reason(), x.idempotencyKey(), x.createdAt())).toList();
    }

    public StockMovementView adjust(UUID tenant, UUID stockId, BigDecimal delta, String reason, String key) {
        requireKey(key);
        if (repository.movementExists(tenant, key)) throw new ConflictException("Idempotency key has already been used");
        StockItem item = repository.find(tenant, stockId, true).orElseThrow(() -> new NotFoundException("Stock item not found"));
        StockItem changed = item.adjust(delta);
        repository.save(tenant, changed);
        if(item.available().compareTo(item.lowStockThreshold())>0 && changed.available().compareTo(changed.lowStockThreshold())<=0) notifyIfLow(tenant,changed);
        UUID movementId = repository.saveMovement(tenant, stockId, "ADJUSTMENT", delta, changed.onHand(), reason, key);
        return new StockMovementView(movementId, stockId, "ADJUSTMENT", delta, changed.onHand(), reason, key, Instant.now());
    }

    /** Reserve configured stock inside the order transaction. Unconfigured vendors keep the existing non-inventory flow. */
    public void reserveForOrder(UUID tenant, OrderView order) {
        if (repository.findReservationByOrder(tenant, order.id()).isPresent()) return;
        List<StockReservationView.Line> lines = new ArrayList<>();
        int configured = 0;
        for (var orderLine : order.lines()) {
            List<StockReservationView.Line> recipe = db == null ? List.of() : db.query("""
                select r.stock_item_id,s.name,r.quantity_per_menu_item
                from inventory.menu_item_recipes r join inventory.stock_items s
                  on s.id=r.stock_item_id and s.tenant_id=r.tenant_id
                where r.tenant_id=? and r.vendor_id=? and r.menu_item_id=? and r.active=true and s.active=true
                order by r.stock_item_id
                """, (rs,n)->new StockReservationView.Line(rs.getObject(1,UUID.class),rs.getString(2),
                    rs.getBigDecimal(3).multiply(BigDecimal.valueOf(orderLine.quantity()))),tenant,order.vendorId(),orderLine.itemId());
            if (!recipe.isEmpty()) {
                configured++;
                lines.addAll(recipe);
                continue;
            }
            var stock = repository.findByVendorAndMenuItem(tenant, order.vendorId(), orderLine.itemId());
            if (stock.isPresent()) {
                configured++;
                lines.add(new StockReservationView.Line(stock.get().id(), stock.get().name(), BigDecimal.valueOf(orderLine.quantity())));
            }
        }
        if (configured == 0) return;
        if (configured != order.lines().size()) throw new ConflictException("Inventory recipe must be configured for every menu item before accepting stock-managed orders");
        reserve(tenant, order.id(), lines);
    }

    /** Release stock on rejection/cancellation and consume it only after delivery is confirmed. */
    public void applyOrderStatus(UUID tenant, UUID orderId, OrderStatus status) {
        if (status != OrderStatus.CANCELLED && status != OrderStatus.REJECTED && status != OrderStatus.DELIVERED) return;
        repository.findReservationByOrder(tenant, orderId).filter(r -> r.status().equals("RESERVED")).ifPresent(reservation -> {
            if (status == OrderStatus.DELIVERED) commit(tenant, reservation.id());
            else release(tenant, reservation.id());
        });
    }

    public StockReservationView reserve(UUID tenant, UUID orderId, List<StockReservationView.Line> requested) {
        if (repository.findReservationByOrder(tenant, orderId).isPresent()) throw new ConflictException("Order already has an inventory reservation");
        if (requested == null || requested.isEmpty()) throw new IllegalArgumentException("At least one reservation line is required");
        List<Reservation.Line> reserved = new ArrayList<>();
        // Aggregate duplicate item lines and lock in a stable order to avoid overselling and reduce deadlocks.
        var quantities = requested.stream().collect(java.util.stream.Collectors.toMap(
                StockReservationView.Line::stockItemId, StockReservationView.Line::quantity, BigDecimal::add));
        var lines = quantities.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey()).toList();
        for (var line : lines) {
            StockItem item = repository.find(tenant, line.getKey(), true).orElseThrow(() -> new NotFoundException("Stock item not found"));
            StockItem updated = item.reserve(line.getValue());
            repository.save(tenant, updated);
            if(item.available().compareTo(item.lowStockThreshold())>0 && updated.available().compareTo(updated.lowStockThreshold())<=0) notifyIfLow(tenant,updated);
            reserved.add(new Reservation.Line(item.id(), item.name(), line.getValue()));
        }
        Reservation reservation = new Reservation(UUID.randomUUID(), orderId, "RESERVED", Instant.now());
        repository.saveReservation(tenant, reservation);
        repository.saveReservationLines(tenant, reservation.id(), reserved);
        return reservationView(reservation, reserved);
    }

    public StockReservationView commit(UUID tenant, UUID reservationId) { return finish(tenant, reservationId, true); }
    public StockReservationView release(UUID tenant, UUID reservationId) { return finish(tenant, reservationId, false); }

    private StockReservationView finish(UUID tenant, UUID id, boolean consume) {
        Reservation reservation = repository.findReservation(tenant, id, true).orElseThrow(() -> new NotFoundException("Reservation not found"));
        Reservation transitioned = reservation.transition(consume ? "COMMITTED" : "RELEASED");
        List<Reservation.Line> lines = repository.reservationLines(tenant, id);
        for (Reservation.Line line : lines) {
            StockItem item = repository.find(tenant, line.stockItemId(), true).orElseThrow(() -> new NotFoundException("Stock item not found"));
            StockItem updated = item.release(line.quantity(), consume);
            repository.save(tenant, updated);
            repository.saveMovement(tenant, item.id(), consume ? "CONSUMPTION" : "RELEASE", consume ? line.quantity().negate() : line.quantity(),
                    updated.onHand(), "Order " + reservation.orderId(), (consume ? "consume:" : "release:") + id + ":" + item.id());
        }
        repository.saveReservation(tenant, transitioned);
        return reservationView(transitioned, lines);
    }

    private void notifyIfLow(UUID tenant,StockItem item){
        if(events!=null && item.lowStockThreshold().signum()>0 && item.available().compareTo(item.lowStockThreshold())<=0)
            events.publishEvent(new InventoryLowStockEvent(tenant,item.vendorId(),item.id(),item.name(),item.unit(),item.available(),item.lowStockThreshold()));
    }

    private StockView view(StockItem item) {
        StockStatus status = !item.active() ? StockStatus.INACTIVE : item.available().signum() == 0 ? StockStatus.OUT_OF_STOCK
                : item.available().compareTo(item.lowStockThreshold()) <= 0 ? StockStatus.LOW : StockStatus.AVAILABLE;
        return new StockView(item.id(), item.vendorId(), item.menuItemId(), item.sku(), item.name(), item.unit(), item.onHand(),
                item.reserved(), item.available(), item.lowStockThreshold(), status, item.updatedAt());
    }
    private static StockReservationView reservationView(Reservation r, List<Reservation.Line> lines) {
        return new StockReservationView(r.id(), r.orderId(), r.status(), lines.stream()
                .map(l -> new StockReservationView.Line(l.stockItemId(), l.itemName(), l.quantity())).toList(), r.createdAt());
    }
    private static void requireKey(String key) { if (key == null || key.isBlank() || key.length() > 120) throw new IllegalArgumentException("A valid idempotency key is required"); }
}
