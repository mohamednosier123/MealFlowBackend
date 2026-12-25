package com.app.office;

import com.app.company.CompanyApi;
import com.app.company.DemoTenantSeeded;
import com.app.identity.Role;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Office Services switched on for the demo company with a few locations and products, and the demo office boy registered. Dev profile only. */
@Component
@Profile("dev")
class DevOfficeSeeder {

    private final JdbcTemplate db;
    private final CompanyApi company;

    DevOfficeSeeder(JdbcTemplate db, CompanyApi company) {
        this.db = db;
        this.company = company;
    }

    @EventListener
    @Order(50)
    void on(DemoTenantSeeded event) {
        try {
            seed(event.tenantId());
        } catch (RuntimeException e) {
            // demo data is a convenience: never stop the application from starting because of it
        }
    }

    private void seed(UUID t) {
        if (db.queryForObject("select count(*) from office.settings where tenant_id=?", Integer.class, t) > 0) return;     // already seeded
        db.update("insert into office.settings(tenant_id,enabled,pay_later_enabled,pay_immediately_enabled,settlement_period,default_credit_limit) values (?,true,true,true,'WEEKLY',300)", t);

        UUID main = location(t, null, "Main Building", "BUILDING");
        location(t, main, "Floor 1", "FLOOR");
        location(t, main, "Floor 2", "FLOOR");
        location(t, null, "Annex", "BUILDING");

        UUID drinks = category(t, "Drinks", 1), snacks = category(t, "Snacks", 2), supplies = category(t, "Office supplies", 3);
        product(t, drinks, "Tea", "10", 40, 10, false);
        product(t, drinks, "Coffee", "20", 25, 10, false);
        product(t, drinks, "Water", "8", 100, 20, false);
        product(t, drinks, "Sugar", "15", 6, 10, false);          // below its minimum on purpose: shows the low-stock alert
        product(t, snacks, "Biscuits", "10", 50, 10, false);
        product(t, snacks, "Chips", "10", 50, 10, false);
        product(t, supplies, "Pen box", "40", 12, 3, false);
        product(t, drinks, "Special coffee (made to order)", "25", 0, 0, true);

        company.employeesWithRole(t, Role.OFFICE_PROVIDER).forEach(e ->
                db.update("insert into office.providers(tenant_id,employee_id,active) values (?,?,true) on conflict do nothing", t, e.id()));
    }

    private UUID location(UUID t, UUID parent, String name, String kind) {
        UUID id = UUID.randomUUID();
        db.update("insert into office.locations(id,tenant_id,parent_id,name,kind) values (?,?,?,?,?)", id, t, parent, name, kind);
        return id;
    }

    private UUID category(UUID t, String name, int order) {
        UUID id = UUID.randomUUID();
        db.update("insert into office.categories(id,tenant_id,name,sort_order) values (?,?,?,?)", id, t, name, order);
        return id;
    }

    private void product(UUID t, UUID category, String name, String price, int stock, int min, boolean madeToOrder) {
        db.update("insert into office.products(id,tenant_id,category_id,name,price,stock_qty,min_stock,made_to_order) values (?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), t, category, name, new BigDecimal(price), stock, min, madeToOrder);
    }
}
