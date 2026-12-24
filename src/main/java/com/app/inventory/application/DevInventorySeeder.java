package com.app.inventory.application;

import com.app.company.DemoTenantSeeded;
import com.app.vendor.VendorApi;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Stock for two of the demo restaurant's dishes: plenty of foul medames, and falafel below its alert level on purpose so the low-stock warning
 * and the "sold out when stock reaches zero" behaviour can be seen. Dev profile only.
 */
@Component
@Profile("dev")
class DevInventorySeeder {

    private final InventoryService inventory;
    private final VendorApi vendors;
    private final JdbcTemplate db;

    DevInventorySeeder(InventoryService inventory, VendorApi vendors, JdbcTemplate db) {
        this.inventory = inventory;
        this.vendors = vendors;
        this.db = db;
    }

    @EventListener
    @Order(60)
    void on(DemoTenantSeeded event) {
        UUID t = event.tenantId();
        var beshendy = vendors.listVendors(t).stream().filter(v -> v.name().toLowerCase().contains("beshendy")).findFirst();
        if (beshendy.isEmpty()) return;
        if (db.queryForObject("select count(*) from inventory.stock_items where tenant_id=? and vendor_id=?", Integer.class, t, beshendy.get().id()) > 0) return;
        try {
            for (var category : vendors.getMenu(t, beshendy.get().id()).categories()) {
                for (var item : category.items()) {
                    if (item.name().contains("Foul")) inventory.create(t, beshendy.get().id(), item.id(), "FOUL-01", "Foul medames portions", "portion", new BigDecimal("60"), new BigDecimal("10"));
                    if (item.name().contains("Falafel")) inventory.create(t, beshendy.get().id(), item.id(), "FALAFEL-01", "Falafel portions", "portion", new BigDecimal("12"), new BigDecimal("15"));
                }
            }
            inventory.create(t, beshendy.get().id(), null, "FLOUR-01", "Flour (ingredient)", "kg", new BigDecimal("25"), new BigDecimal("5"));
        } catch (RuntimeException e) {
            // demo data is a convenience: never stop the application from starting because of it
        }
    }
}
