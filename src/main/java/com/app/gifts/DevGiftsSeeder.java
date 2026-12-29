package com.app.gifts;

import com.app.company.CompanyApi;
import com.app.company.DemoTenantSeeded;
import com.app.company.EmployeeView;
import com.app.payment.VendorSettlementApi;
import com.app.shared.Money;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Demo data for gifts: one Ramadan campaign waiting for the administrator to approve its quote, and one Eid campaign that already
 * arrived and is half handed out, so the office boy has something to record. Dev profile only.
 */
@Component
@Profile("dev")
class DevGiftsSeeder {

    private final JdbcTemplate db;
    private final CompanyApi company;
    private final VendorSettlementApi settlements;
    private final VendorApi vendors;

    DevGiftsSeeder(JdbcTemplate db, CompanyApi company, VendorSettlementApi settlements, VendorApi vendors) {
        this.db = db;
        this.company = company;
        this.settlements = settlements;
        this.vendors = vendors;
    }

    @EventListener
    @Order(55)
    void on(DemoTenantSeeded event) {
        try {
            // the settlement and audit calls below need the tenant, exactly as a request would have it
            com.app.shared.TenantContext.set(event.tenantId());
            seed(event.tenantId());
        } catch (RuntimeException e) {
            // demo data is a convenience: never stop the application from starting because of it
        } finally {
            com.app.shared.TenantContext.clear();
        }
    }

    private void seed(UUID t) {
        if (db.queryForObject("select count(*) from gifts.campaigns where tenant_id=?", Integer.class, t) > 0) return;
        UUID admin = company.employeesWithRole(t, com.app.identity.Role.COMPANY_ADMIN).stream().map(EmployeeView::id).findFirst().orElse(null);
        if (admin == null) return;
        // a gift supplier is its own kind of supplier, so it never shows up among the restaurants employees order from
        VendorView giftShop = vendors.listVendors(t).stream().filter(v -> v.type() == VendorType.GIFT_SHOP).findFirst()
                .orElseGet(() -> vendors.createVendor(t, "دار الهدايا Dar El-Gift", "دار الهدايا", "Dar El-Gift", VendorType.GIFT_SHOP,
                        "هدايا المناسبات", "هدايا المناسبات", "Occasion gifts", Money.egp("0")));
        UUID supplier = giftShop.id();
        String supplierName = giftShop.name();
        List<UUID> people = company.listEmployees(t).stream().filter(EmployeeView::active).map(EmployeeView::id).limit(12).toList();
        if (people.isEmpty()) return;

        // waiting for the administrator: a quote is on the table, nothing is committed yet
        UUID ramadan = campaign(t, admin, "RAMADAN", "Ramadan", "Ramadan gift box", "A box of dates, nuts and a small lantern", people.size(), 1,
                LocalDate.now().plusDays(10), "QUOTED", 9);
        quote(t, ramadan, supplier, supplierName, new BigDecimal("250"), people.size(), LocalDate.now().plusDays(8), "PROPOSED", 1);
        recipients(t, ramadan, people, 1);

        // already arrived and half handed out: the office boy has something to record
        UUID eid = campaign(t, admin, "EID", "Eid", "Eid chocolate box", "Belgian chocolate with an Eid card", people.size(), 1,
                LocalDate.now().plusDays(2), "RECEIVED", 5);
        BigDecimal total = GiftRules.quoteTotal(new BigDecimal("180"), people.size());
        UUID quote = quote(t, eid, supplier, supplierName, new BigDecimal("180"), people.size(), LocalDate.now(), "APPROVED", 1);
        BigDecimal rate = new BigDecimal("0.08"), margin = GiftRules.margin(total, rate);
        UUID settlement = settlements.recordSupplierPayout(t, supplier, supplierName, LocalDate.now(), total, rate, "GIFT", eid, admin);
        db.update("update gifts.campaigns set approved_quote_id=?,approved_total=?,margin_rate=?,margin_amount=?,supplier_net=?,settlement_id=?,approved_at=now(),received_at=now(),supplier_vendor_id=? "
                + "where tenant_id=? and id=?", quote, total, rate, margin, total.subtract(margin), settlement, supplier, t, eid);
        recipients(t, eid, people, 1);
        db.update("update gifts.campaign_recipients set handed_out_at=now() where campaign_id=? and employee_id=?", eid, people.get(0));
        if (people.size() > 1) {
            db.update("update gifts.campaign_recipients set handed_out_at=now() where campaign_id=? and employee_id=?", eid, people.get(1));
        }
        event(t, ramadan, admin, "DRAFT", "QUOTED");
        event(t, eid, admin, "APPROVED", "RECEIVED");
    }

    private UUID campaign(UUID t, UUID admin, String occasion, String label, String item, String description, int people, int perRecipient,
                          LocalDate delivery, String status, int leadDays) {
        UUID id = UUID.randomUUID();
        db.update("insert into gifts.campaigns(id,tenant_id,occasion,occasion_label,item_name,item_description,quantity_per_recipient,delivery_date,recipient_scope,"
                        + "recipient_count,status,reminder_lead_days,reminder_due_at,created_by) values (?,?,?,?,?,?,?,?,'ALL',?,?,?,?,?)",
                id, t, occasion, label, item, description, perRecipient, delivery, people, status, leadDays,
                GiftRules.reminderDue(delivery, leadDays, java.time.ZoneId.of("Africa/Cairo")), admin);
        return id;
    }

    private UUID quote(UUID t, UUID campaign, UUID supplier, String supplierName, BigDecimal unitPrice, int people, LocalDate promised, String status, int version) {
        UUID id = UUID.randomUUID();
        db.update("insert into gifts.quotes(id,tenant_id,campaign_id,version,supplier_vendor_id,supplier_name,unit_price,total,promised_date,status) values (?,?,?,?,?,?,?,?,?,?)",
                id, t, campaign, version, supplier, supplierName, unitPrice, GiftRules.quoteTotal(unitPrice, people), promised, status);
        db.update("update gifts.campaigns set supplier_vendor_id=? where id=?", supplier, campaign);
        return id;
    }

    private void recipients(UUID t, UUID campaign, List<UUID> people, int perRecipient) {
        for (UUID person : people) {
            db.update("insert into gifts.campaign_recipients(campaign_id,tenant_id,employee_id,quantity) values (?,?,?,?) on conflict do nothing", campaign, t, person, perRecipient);
        }
    }

    private void event(UUID t, UUID campaign, UUID by, String from, String to) {
        db.update("insert into gifts.campaign_events(id,tenant_id,campaign_id,from_status,to_status,by_user) values (?,?,?,?,?,?)", UUID.randomUUID(), t, campaign, from, to, by);
    }
}
