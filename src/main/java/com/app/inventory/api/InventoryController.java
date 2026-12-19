package com.app.inventory.api;

import com.app.inventory.StockMovementView;
import com.app.inventory.StockReservationView;
import com.app.inventory.StockView;
import com.app.inventory.application.InventoryService;
import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/inventory")
class InventoryController {
    private static final String MANAGERS = "hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER','SUPER_ADMIN')";
    record CreateStockRequest(UUID menuItemId, String sku, @NotBlank String name, @NotBlank String unit,
                              @NotNull @DecimalMin("0.0") BigDecimal openingQuantity,
                              @DecimalMin("0.0") BigDecimal lowStockThreshold) {}
    record AdjustmentRequest(@NotNull BigDecimal quantityDelta, @NotBlank String reason, @NotBlank String idempotencyKey) {}
    record ReserveLine(@NotNull UUID stockItemId, @NotNull @Positive BigDecimal quantity) {}
    record ReserveRequest(@NotNull UUID orderId, @NotNull List<@Valid ReserveLine> lines) {}
    record ReservationResponse(UUID id, UUID orderId, String status, List<StockReservationView.Line> lines, java.time.Instant createdAt) {}
    record RecipeLine(@NotNull UUID stockItemId,@NotNull @Positive BigDecimal quantityPerMenuItem) {}
    record RecipeRequest(@NotNull List<@Valid RecipeLine> components) {}
    record RecipeComponent(UUID stockItemId,String stockName,String unit,BigDecimal quantityPerMenuItem) {}
    private final InventoryService inventory;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final com.app.vendor.VendorApi vendors;
    private final com.app.audit.AuditService audit;
    InventoryController(InventoryService inventory,org.springframework.jdbc.core.JdbcTemplate db,com.app.vendor.VendorApi vendors,com.app.audit.AuditService audit) {
        this.inventory=inventory; this.db=db; this.vendors=vendors; this.audit=audit;
    }

    @GetMapping("/vendors/{vendorId}/stock")
    @PreAuthorize(MANAGERS)
    List<StockView> list(@PathVariable UUID vendorId) { return inventory.list(TenantContext.require(),vendorId); }

    @PostMapping("/vendors/{vendorId}/stock")
    @PreAuthorize(MANAGERS)
    @ResponseStatus(HttpStatus.CREATED)
    StockView create(@PathVariable UUID vendorId, @Valid @RequestBody CreateStockRequest r) {
        var created=inventory.create(TenantContext.require(),vendorId,r.menuItemId(),r.sku(),r.name(),r.unit(),r.openingQuantity(),r.lowStockThreshold());
        audit.record(actor(),"INVENTORY_ITEM_CREATED","STOCK_ITEM",created.id().toString(),"{}");
        return created;
    }

    @GetMapping("/stock/{stockId}/movements")
    @PreAuthorize(MANAGERS)
    List<StockMovementView> movements(@PathVariable UUID stockId) { return inventory.movements(TenantContext.require(), stockId); }

    @PostMapping("/stock/{stockId}/adjustments")
    @PreAuthorize(MANAGERS)
    StockMovementView adjust(@PathVariable UUID stockId, @Valid @RequestBody AdjustmentRequest r) {
        var movement=inventory.adjust(TenantContext.require(),stockId,r.quantityDelta(),r.reason(),r.idempotencyKey());
        audit.record(actor(),"INVENTORY_ADJUSTED","STOCK_ITEM",stockId.toString(),"{\"movementId\":\""+movement.id()+"\"}");
        return movement;
    }

    @PostMapping("/reservations")
    @PreAuthorize(MANAGERS)
    @ResponseStatus(HttpStatus.CREATED)
    ReservationResponse reserve(@Valid @RequestBody ReserveRequest r) {
        var result=inventory.reserve(TenantContext.require(),r.orderId(),r.lines().stream().map(x->new StockReservationView.Line(x.stockItemId(),null,x.quantity())).toList());
        return new ReservationResponse(result.id(),result.orderId(),result.status(),result.lines(),result.createdAt());
    }
    @PostMapping("/reservations/{id}/commit") @PreAuthorize(MANAGERS)
    ReservationResponse commit(@PathVariable UUID id) {
        var result=inventory.commit(TenantContext.require(),id); audit.record(actor(),"INVENTORY_RESERVATION_COMMITTED","INVENTORY_RESERVATION",id.toString(),"{}"); return response(result);
    }
    @PostMapping("/reservations/{id}/release") @PreAuthorize(MANAGERS)
    ReservationResponse release(@PathVariable UUID id) {
        var result=inventory.release(TenantContext.require(),id); audit.record(actor(),"INVENTORY_RESERVATION_RELEASED","INVENTORY_RESERVATION",id.toString(),"{}"); return response(result);
    }

    @PutMapping("/vendors/{vendorId}/menu-items/{menuItemId}/recipe")
    @PreAuthorize(MANAGERS)
    @org.springframework.transaction.annotation.Transactional
    List<RecipeComponent> replaceRecipe(@PathVariable UUID vendorId,@PathVariable UUID menuItemId,@Valid @RequestBody RecipeRequest request) {
        UUID tenant=TenantContext.require();
        vendors.priceItems(tenant,vendorId,List.of(menuItemId));
        if(request.components().isEmpty() || request.components().size()>100)
            throw new IllegalArgumentException("Recipe must contain between 1 and 100 components");
        var ids=request.components().stream().map(RecipeLine::stockItemId).toList();
        if(ids.stream().distinct().count()!=ids.size()) throw new IllegalArgumentException("Duplicate stock components are not allowed");
        Integer valid=db.queryForObject("select count(*) from inventory.stock_items where tenant_id=? and vendor_id=? and id in ("+
            String.join(",",java.util.Collections.nCopies(ids.size(),"?"))+") and active=true",Integer.class,
            java.util.stream.Stream.concat(java.util.stream.Stream.of(tenant,vendorId),ids.stream()).toArray());
        if(valid==null||valid!=ids.size()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"Every recipe component must be active stock belonging to this vendor");
        db.update("delete from inventory.menu_item_recipes where tenant_id=? and menu_item_id=?",tenant,menuItemId);
        for(RecipeLine line:request.components()) db.update("""
            insert into inventory.menu_item_recipes(id,tenant_id,vendor_id,menu_item_id,stock_item_id,quantity_per_menu_item)
            values(?,?,?,?,?,?)
            """,UUID.randomUUID(),tenant,vendorId,menuItemId,line.stockItemId(),line.quantityPerMenuItem());
        audit.record(actor(),"INVENTORY_RECIPE_REPLACED","MENU_ITEM",menuItemId.toString(),"{\"componentCount\":"+ids.size()+"}");
        return recipeRows(tenant,vendorId,menuItemId);
    }

    @GetMapping("/vendors/{vendorId}/menu-items/{menuItemId}/recipe")
    @PreAuthorize(MANAGERS)
    List<RecipeComponent> recipe(@PathVariable UUID vendorId,@PathVariable UUID menuItemId) {
        UUID tenant=TenantContext.require();
        vendors.priceItems(tenant,vendorId,List.of(menuItemId));
        return recipeRows(tenant,vendorId,menuItemId);
    }
    private List<RecipeComponent> recipeRows(UUID tenant,UUID vendor,UUID menuItem) {
        return db.query("""
            select r.stock_item_id,s.name,s.unit,r.quantity_per_menu_item
            from inventory.menu_item_recipes r join inventory.stock_items s on s.id=r.stock_item_id and s.tenant_id=r.tenant_id
            where r.tenant_id=? and r.vendor_id=? and r.menu_item_id=? and r.active=true order by s.name
            """,(rs,n)->new RecipeComponent(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getBigDecimal(4)),tenant,vendor,menuItem);
    }

    private UUID actor(){ return UUID.fromString(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getName()); }
    private static ReservationResponse response(StockReservationView x) { return new ReservationResponse(x.id(),x.orderId(),x.status(),x.lines(),x.createdAt()); }
}
