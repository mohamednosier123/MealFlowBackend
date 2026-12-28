package com.app.buffet;

import com.app.company.DemoTenantSeeded;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** One open buffet (a shared breakfast tomorrow morning) with a few dishes, so employees can reserve and the buffet operator can manage it. Dev profile only. */
@Component
@Profile("dev")
class DevBuffetSeeder {

    private final JdbcTemplate db;

    DevBuffetSeeder(JdbcTemplate db) { this.db = db; }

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
        assignOperator(t);
        if (db.queryForObject("select count(*) from buffet_sessions where tenant_id=?", Integer.class, t) > 0) return;
        var vendor = db.query("select id from vendor.vendors where tenant_id=? and lower(name) like '%beshendy%'", (rs, n) -> (UUID) rs.getObject(1), t).stream().findFirst();
        if (vendor.isEmpty()) return;
        ZonedDateTime tomorrow = ZonedDateTime.now(ZoneId.of("Africa/Cairo")).plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0);
        UUID session = UUID.randomUUID();
        db.update("insert into buffet_sessions(id,tenant_id,vendor_id,name,description,starts_at,ends_at,capacity) values (?,?,?,?,?,?,?,?)",
                session, t, vendor.get(), "Team breakfast buffet", "Egyptian breakfast for the whole team", tomorrow.toOffsetDateTime(), tomorrow.plusHours(2).toOffsetDateTime(), 30);
        item(t, session, "Foul medames", "25.00", 40);
        item(t, session, "Falafel", "20.00", 60);
        item(t, session, "Eggs and cheese", "35.00", 30);
    }

    /**
     * The demo buffet belongs to the demo operator, so the role can be tried without an administrator assigning it first.
     * One buffet per operator, and only when nothing has been assigned yet.
     */
    private void assignOperator(UUID t) {
        var vendor = db.query("select id from vendor.vendors where tenant_id=? and lower(name) like '%beshendy%'", (rs, n) -> (UUID) rs.getObject(1), t).stream().findFirst();
        if (vendor.isEmpty()) return;
        db.update("""
            insert into buffet_operators(tenant_id,employee_id,vendor_id)
            select e.tenant_id,e.id,? from company.employees e
            where e.tenant_id=? and e.email='buffet@demo.local'
              and not exists (select 1 from buffet_operators o where o.tenant_id=e.tenant_id and o.employee_id=e.id)
            """, vendor.get(), t);
    }

    private void item(UUID t, UUID session, String name, String price, int quantity) {
        db.update("insert into buffet_items(id,tenant_id,session_id,name,price,quantity) values (?,?,?,?,?::numeric,?)", UUID.randomUUID(), t, session, name, price, quantity);
    }
}
