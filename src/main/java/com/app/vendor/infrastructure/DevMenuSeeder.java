package com.app.vendor.infrastructure;

import com.app.company.DemoTenantSeeded;
import com.app.shared.Money;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Demo catalog for local development only (profile "dev"). Every name is stored twice, Arabic and English, so a client shows the
 * name that matches the reader's language instead of one string holding both. Each restaurant is added only if it is missing, so
 * existing databases get it without a reset and administrators' edits are untouched.
 */
@Component
@Profile("dev")
class DevMenuSeeder {

    private final VendorApi vendors;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    DevMenuSeeder(VendorApi vendors, org.springframework.jdbc.core.JdbcTemplate db) { this.vendors = vendors; this.db = db; }

    @EventListener
    @org.springframework.core.annotation.Order(10)
    void on(DemoTenantSeeded event) {
        UUID t = event.tenantId();
        boolean hasBeshendy = vendors.listVendors(t).stream().anyMatch(v -> v.name().toLowerCase().contains("beshendy"));
        boolean hasCoffee = vendors.listVendors(t).stream().anyMatch(v -> v.name().toLowerCase().contains("coffee corner"));
        // The demo vendor manager runs the first restaurant; without this link a vendor manager sees no orders at all.
        db.query("select e.id, (select v.id from vendor.vendors v where v.tenant_id=e.tenant_id order by v.name limit 1) from company.employees e where e.tenant_id=? and e.email='vendor@demo.local'",
                rs -> {
                    // a ResultSetExtractor arrives before the first row: without this the demo start-up fails on a fresh database
                    if (!rs.next()) return null;
                    java.util.UUID employee = rs.getObject(1, java.util.UUID.class), vendor = rs.getObject(2, java.util.UUID.class);
                    if (employee != null && vendor != null) {
                        db.update("insert into vendor.vendor_managers(tenant_id, employee_id, vendor_id) values(?,?,?) on conflict do nothing", t, employee, vendor);
                    }
                    return null;
                }, t);

        if (!hasBeshendy) {
            VendorView v = vendors.createVendor(t, "بشندي Beshendy", "بشندي", "Beshendy", VendorType.RESTAURANT, "فطار مصري وساندوتشات", "فطار مصري وساندوتشات", "Egyptian breakfast and sandwiches", Money.egp("20"));
            vendors.setPhone(t, v.id(), "+201000000001");   // demo number
            UUID breakfast = vendors.addCategory(t, v.id(), "فطار Breakfast", "فطار", "Breakfast").id();
            UUID drinks = vendors.addCategory(t, v.id(), "مشروبات Drinks", "مشروبات", "Drinks").id();
            vendors.addItem(t, v.id(), breakfast, "فول مدمس Foul medames", "فول مدمس", "Foul medames", "مع عيش وسلطة", Money.egp("25"), null);
            vendors.addItem(t, v.id(), breakfast, "طعمية Falafel", "طعمية", "Falafel", "خمس قطع بالطحينة", Money.egp("20"), null);
            vendors.addItem(t, v.id(), breakfast, "بيض وجبنة Eggs and cheese", "بيض وجبنة", "Eggs and cheese", null, Money.egp("35"), null);
            vendors.addItem(t, v.id(), breakfast, "طبق جبنة Cheese platter", "طبق جبنة", "Cheese platter", null, Money.egp("45"), null);
            vendors.addItem(t, v.id(), breakfast, "بطاطس Potato", "بطاطس", "Potato", "بطاطس محمرة", Money.egp("25"), null);
            vendors.addItem(t, v.id(), drinks, "شاي Tea", "شاي", "Tea", null, Money.egp("10"), null);
            vendors.addItem(t, v.id(), drinks, "عصير برتقال Fresh orange juice", "عصير برتقال", "Fresh orange juice", null, Money.egp("30"), null);
        }
        if (!hasCoffee) {
            VendorView v = vendors.createVendor(t, "Demo Coffee Corner", "كوفي كورنر", "Demo Coffee Corner", VendorType.COFFEE_SHOP, "قهوة ومشروبات باردة ومخبوزات", "قهوة ومشروبات باردة ومخبوزات", "Coffee, cold drinks and pastries", Money.egp("10"));
            vendors.setPhone(t, v.id(), "+201000000002");   // demo number
            UUID hot = vendors.addCategory(t, v.id(), "مشروبات ساخنة Hot drinks", "مشروبات ساخنة", "Hot drinks").id();
            UUID cold = vendors.addCategory(t, v.id(), "مشروبات باردة Cold drinks", "مشروبات باردة", "Cold drinks").id();
            UUID bakery = vendors.addCategory(t, v.id(), "مخبوزات Bakery", "مخبوزات", "Bakery").id();
            vendors.addItem(t, v.id(), hot, "إسبريسو Espresso", "إسبريسو", "Espresso", null, Money.egp("35"), null);
            vendors.addItem(t, v.id(), hot, "كابتشينو Cappuccino", "كابتشينو", "Cappuccino", null, Money.egp("45"), null);
            vendors.addItem(t, v.id(), hot, "لاتيه Latte", "لاتيه", "Latte", null, Money.egp("50"), null);
            vendors.addItem(t, v.id(), cold, "آيس لاتيه Iced latte", "آيس لاتيه", "Iced latte", null, Money.egp("55"), null);
            vendors.addItem(t, v.id(), bakery, "كرواسون زبدة Butter croissant", "كرواسون زبدة", "Butter croissant", null, Money.egp("35"), null);
        }
    }
}
