package com.app.delivery;

import com.app.audit.AuditService;
import com.app.shared.TenantContext;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The pool a ready order waits in, and the offer that takes it out of the pool for one minute.
 *
 * <p>A ready order is offered to one driver at a time. The offer expires by itself, so a driver who is away costs the
 * order sixty seconds and nothing else: the scheduler puts it back in the pool and offers it to the next one. Any
 * driver may also pick an order straight out of the pool.
 */
@RestController
@RequestMapping("/api/v1/driver")
class DriverPoolController {

    record PoolOrder(UUID orderId, UUID deliveryId, String vendorName, String employeeName, String deliveryLabel, BigDecimal deliveryFee,
                     OffsetDateTime readySince, OffsetDateTime offeredUntil, boolean offeredToMe) {}

    private final JdbcTemplate db;
    private final AuditService audit;

    DriverPoolController(JdbcTemplate db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /** What this driver can take right now: the pool, plus the offers that are waiting on their answer. */
    @GetMapping("/deliveries/available")
    @PreAuthorize("hasRole('DRIVER')")
    List<PoolOrder> available() {
        UUID tenant = TenantContext.require();
        UUID me = caller();
        return db.query("""
                select a.order_id, o.vendor_name, e.full_name, o.delivery_label, o.delivery_fee, o.created_at,
                       a.offered_until, a.driver_user_id, a.id
                from delivery_assignments a
                join ordering.orders o on o.id = a.order_id and o.tenant_id = a.tenant_id
                join company.employees e on e.id = o.employee_id and e.tenant_id = o.tenant_id
                where a.tenant_id = ? and o.status = 'READY'
                  and (a.status = 'AVAILABLE'
                       or (a.status = 'OFFERED' and (a.driver_user_id = ? or a.offered_until < now())))
                order by a.offered_until nulls first, o.created_at
                """, (rs, n) -> new PoolOrder(rs.getObject(1, UUID.class), rs.getObject(9, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getBigDecimal(5), rs.getObject(6, OffsetDateTime.class), rs.getObject(7, OffsetDateTime.class),
                me.equals(rs.getObject(8, UUID.class))), tenant, me);
    }

    /** Taking an order: from the pool, or from an offer that names this driver. */
    @PostMapping("/deliveries/{orderId}/claim")
    @PreAuthorize("hasRole('DRIVER')")
    @org.springframework.transaction.annotation.Transactional
    PoolOrder claim(@PathVariable UUID orderId) {
        UUID tenant = TenantContext.require();
        UUID me = caller();
        int taken = db.update("""
                update delivery_assignments set driver_user_id = ?, status = 'ASSIGNED', offered_until = null,
                       last_offered_driver = null, updated_at = now()
                where tenant_id = ? and order_id = ?
                  and (status = 'AVAILABLE' or (status = 'OFFERED' and (driver_user_id = ? or offered_until < now())))
                """, me, tenant, orderId, me);
        if (taken == 0) {
            // Saying "another driver took it" when nobody took it is worse than saying nothing: the pool is filled by a
            // scheduler, so a driver who is faster than it finds no row at all. He gets the order under the same rule the
            // scheduler uses, and only a row that exists and belongs to someone else is a refusal.
            java.util.List<Object[]> state = db.query("select status, driver_user_id, offered_until from delivery_assignments where tenant_id=? and order_id=?",
                    (rs, n) -> new Object[]{rs.getString(1), rs.getObject(2, UUID.class), rs.getObject(3, java.time.OffsetDateTime.class)}, tenant, orderId);
            if (state.isEmpty()) {
                int created = db.update("""
                        insert into delivery_assignments(id, tenant_id, order_id, driver_user_id, status)
                        select gen_random_uuid(), o.tenant_id, o.id, ?, 'ASSIGNED'
                        from ordering.orders o
                        join vendor.vendors v on v.id = o.vendor_id and v.tenant_id = o.tenant_id
                        where o.tenant_id = ? and o.id = ? and o.status = 'READY' and v.delivers = false
                        on conflict (tenant_id, order_id) do nothing
                        """, me, tenant, orderId);
                if (created == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "DELIVERY_NOT_OPEN: this order is not out for delivery yet");
                db.update("insert into delivery_events(id,tenant_id,delivery_id,status,by_user) "
                        + "select ?, ?, id, 'ASSIGNED', ? from delivery_assignments where tenant_id=? and order_id=?",
                        UUID.randomUUID(), tenant, me, tenant, orderId);
                audit.record(me, "DELIVERY_CLAIMED", "DELIVERY", orderId.toString(), "{}");
                return poolRow(tenant, orderId, me).stream().findFirst()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            }
            Object[] row = state.get(0);
            boolean mine = me.equals(row[1]);
            String status = (String) row[0];
            if ("OFFERED".equals(status) && !mine) throw new ResponseStatusException(HttpStatus.CONFLICT, "DELIVERY_OFFERED: another driver is being offered this order right now");
            throw new ResponseStatusException(HttpStatus.CONFLICT, "DELIVERY_NOT_AVAILABLE: this order is already taken");
        }
        db.update("insert into delivery_events(id,tenant_id,delivery_id,status,by_user) "
                + "select ?, ?, id, 'ASSIGNED', ? from delivery_assignments where tenant_id=? and order_id=?",
                UUID.randomUUID(), tenant, me, tenant, orderId);
        audit.record(me, "DELIVERY_CLAIMED", "DELIVERY", orderId.toString(), "{}");
        return poolRow(tenant, orderId, me).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /** One order as the driver's screen reads it. */
    private java.util.List<PoolOrder> poolRow(UUID tenant, UUID orderId, UUID me) {
        return db.query("""
                select a.order_id, o.vendor_name, e.full_name, o.delivery_label, o.delivery_fee, o.created_at,
                       a.offered_until, a.driver_user_id, a.id
                from delivery_assignments a
                join ordering.orders o on o.id = a.order_id and o.tenant_id = a.tenant_id
                join company.employees e on e.id = o.employee_id and e.tenant_id = o.tenant_id
                where a.tenant_id = ? and a.order_id = ?
                """, (rs, n) -> new PoolOrder(rs.getObject(1, UUID.class), rs.getObject(9, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getBigDecimal(5), rs.getObject(6, OffsetDateTime.class), rs.getObject(7, OffsetDateTime.class),
                me.equals(rs.getObject(8, UUID.class))), tenant, orderId);
    }

    /** "Not mine": the order goes back to the pool now instead of waiting out the minute. */
    @PostMapping("/deliveries/{orderId}/decline")
    @PreAuthorize("hasRole('DRIVER')")
    @org.springframework.transaction.annotation.Transactional
    void decline(@PathVariable UUID orderId) {
        UUID tenant = TenantContext.require();
        UUID me = caller();
        int released = db.update("""
                update delivery_assignments set status = 'AVAILABLE', driver_user_id = null, offered_until = null,
                       last_offered_driver = ?, updated_at = now()
                where tenant_id = ? and order_id = ? and status = 'OFFERED' and driver_user_id = ?
                """, me, tenant, orderId, me);
        if (released > 0) {
            db.update("insert into delivery_events(id,tenant_id,delivery_id,status,by_user) "
                    + "select ?, ?, id, 'AVAILABLE', ? from delivery_assignments where tenant_id=? and order_id=?",
                    UUID.randomUUID(), tenant, me, tenant, orderId);
            audit.record(me, "DELIVERY_DECLINED", "DELIVERY", orderId.toString(), "{}");
            return;
        }
        // Saying "not offered to you" to every case told a driver nothing: an order that does not exist, one that is
        // waiting in the pool for whoever takes it, one another driver is being offered, and one he already has all
        // read the same. Each of them now says what it actually is, in the driver's own language.
        java.util.List<Object[]> state = db.query("select status, driver_user_id, offered_until from delivery_assignments where tenant_id=? and order_id=?",
                (rs, n) -> new Object[]{rs.getString(1), rs.getObject(2, UUID.class), rs.getObject(3, java.time.OffsetDateTime.class)}, tenant, orderId);
        if (state.isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "DELIVERY_NOT_FOUND: مفيش توصيلة بالرقم ده");
        Object[] row = state.get(0);
        String status = (String) row[0];
        boolean mine = me.equals(row[1]);
        if ("ASSIGNED".equals(status) && mine)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "DELIVERY_ALREADY_YOURS: التوصيلة دي معاك بالفعل، مش محتاجة رفض");
        if ("ASSIGNED".equals(status))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "DELIVERY_TAKEN: التوصيلة دي واخدها مندوب تاني");
        if ("OFFERED".equals(status))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "DELIVERY_OFFERED_ELSEWHERE: التوصيلة دي معروضة على مندوب تاني دلوقتي");
        throw new ResponseStatusException(HttpStatus.CONFLICT, "DELIVERY_NOT_OFFERED: التوصيلة دي في الپول ومش معروضة عليك، خدها الأول وبعدين تقدر ترفضها");
    }

    private UUID caller() {
        return UUID.fromString(SecurityContextHolder.getContext().getAuthentication().getName());
    }
}
