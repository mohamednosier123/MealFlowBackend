package com.app.payment;

import com.app.audit.AuditService;
import com.app.shared.TenantContext;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Cash for an order is confirmed by the person who takes it: the restaurant's own people, or the driver carrying that
 * order. The same person confirms handing it back if the order is called off. Nothing is posted to the ledger: a cash
 * order is already booked as paid when it is placed; this records that the money really changed hands.
 */
@RestController
@RequestMapping("/api/v1/payments/cash-desk")
class CashDeskController {

    record CashLine(UUID orderId, String employeeName, BigDecimal amount, boolean toGiveBack) {}

    /** The caller is one of the restaurant's people, or the driver of this order. Parameters: employee, user. */
    private static final String MINE = """
             (exists(select 1 from vendor.vendor_managers m where m.tenant_id=o.tenant_id and m.vendor_id=o.vendor_id and m.employee_id=?)
              or exists(select 1 from delivery_assignments d where d.tenant_id=o.tenant_id and d.order_id=o.id and d.driver_user_id=?))
            """;

    private final JdbcTemplate db;
    private final AuditService audit;

    CashDeskController(JdbcTemplate db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /** What the caller still has to take, and what he has to give back. */
    @GetMapping
    List<CashLine> mine() {
        UUID tenant = TenantContext.require(), user = user(), me = employee(tenant, user);
        return db.query("""
                select o.id, e.full_name, o.employee_pays, false as back, o.created_at
                  from ordering.orders o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
                 where o.tenant_id=? and o.payment_mode='CASH' and o.employee_pays>0
                   and o.status not in ('CANCELLED','REJECTED','SHARED','SUBMITTED')
                   and not exists(select 1 from payment_intents p where p.tenant_id=o.tenant_id and p.order_id=o.id and p.status='PAID')
                   and""" + MINE + """
                union all
                select o.id, e.full_name, p.amount, true, o.created_at
                  from payment_intents p
                  join ordering.orders o on o.id=p.order_id and o.tenant_id=p.tenant_id
                  join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
                 where p.tenant_id=? and p.status='REFUND_PENDING' and p.cash_received_by=?
                 order by created_at desc
                 limit 100
                """, (rs, n) -> new CashLine(rs.getObject(1, UUID.class), rs.getString(2), rs.getBigDecimal(3), rs.getBoolean(4)),
                tenant, me, user, tenant, me);
    }

    /** "I have the cash." Pressing it again changes nothing. */
    @PostMapping("/{orderId}/received")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void received(@PathVariable UUID orderId) {
        UUID tenant = TenantContext.require(), user = user(), me = employee(tenant, user);
        var order = db.query("select o.employee_id, o.employee_pays, o.status, o.payment_mode from ordering.orders o where o.tenant_id=? and o.id=? and"
                        + MINE + "for update of o",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getBigDecimal(2), rs.getString(3), rs.getString(4)},
                tenant, orderId, me, user).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "NOT_ALLOWED: this order's cash is not yours to take"));
        if (!"CASH".equals(order[3])) throw new ResponseStatusException(HttpStatus.CONFLICT, "ORDER_NOT_CASH: this order is not paid in cash");
        if ("CANCELLED".equals(order[2]) || "REJECTED".equals(order[2]))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "ORDER_CANCELLED: the order was called off and owes nothing");
        Integer paid = db.queryForObject("select count(*) from payment_intents where tenant_id=? and order_id=? and status='PAID'",
                Integer.class, tenant, orderId);
        if (paid != null && paid > 0) return;
        // The employee's own request to pay cash, if he sent one, is the same money: it is answered, not doubled.
        db.update("update payment_intents set status='CANCELLED',updated_at=now() where tenant_id=? and order_id=? and status='PENDING_CASH_CONFIRMATION'",
                tenant, orderId);
        db.update("""
                insert into payment_intents(id,tenant_id,employee_id,order_id,provider,idempotency_key,amount,status,cash_received_at,cash_received_by,settled_at,settled_by)
                values (?,?,?,?,'CASH',?,?,'PAID',now(),?,now(),?)
                """, UUID.randomUUID(), tenant, order[0], orderId, "cash-desk:" + orderId, order[1], me, user);
        db.update("update ordering.orders set payment_status='PAID',version=version+1 where tenant_id=? and id=?", tenant, orderId);
        audit.record(user, "CASH_RECEIVED", "ORDER", orderId.toString(), "{}");
    }

    /** "I gave it back." Only the person who took it can say so. */
    @PostMapping("/{orderId}/returned")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void returned(@PathVariable UUID orderId) {
        UUID tenant = TenantContext.require(), user = user(), me = employee(tenant, user);
        int changed = db.update("""
                update payment_intents set status='REFUNDED',refund_reason='Cash handed back',refunded_at=now(),refunded_by=?,updated_at=now()
                 where tenant_id=? and order_id=? and status='REFUND_PENDING' and cash_received_by=?
                """, user, tenant, orderId, me);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "NOTHING_TO_RETURN: there is no cash of yours to give back on this order");
        db.update("update ordering.orders set payment_status='REFUNDED',version=version+1 where tenant_id=? and id=?", tenant, orderId);
        audit.record(user, "CASH_RETURNED", "ORDER", orderId.toString(), "{}");
    }

    private static UUID user() {
        return UUID.fromString(SecurityContextHolder.getContext().getAuthentication().getName());
    }

    private UUID employee(UUID tenant, UUID user) {
        return db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, user).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Employee profile required"));
    }
}
