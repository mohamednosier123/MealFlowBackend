package com.app.ordering.api;

import com.app.shared.TenantContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The employee's own statement: every order of the period, in the state it ended in. An order that was cancelled or
 * rejected stays in the list with its reason, because a month that hides what happened is not a statement.
 */
@RestController
@RequestMapping("/api/v1/me/orders")
class MyOrdersStatementController {

    record Row(UUID orderId, String vendorName, OffsetDateTime createdAt, String status, BigDecimal itemsTotal,
               BigDecimal deliveryFee, BigDecimal companySubsidy, BigDecimal employeePays, String paymentMethod,
               String paymentStatus, String cancelledReason) {}

    record Statement(LocalDate from, LocalDate to, List<Row> rows, BigDecimal ordersTotal, BigDecimal companyTotal,
                     BigDecimal employeeTotal) {}

    private final JdbcTemplate db;
    private final java.time.ZoneId zone;

    MyOrdersStatementController(JdbcTemplate db,
                                @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.db = db;
        this.zone = java.time.ZoneId.of(zone);
    }

    @GetMapping("/statement")
    Statement statement(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                        @AuthenticationPrincipal Jwt jwt) {
        UUID tenant = TenantContext.require();
        UUID employee = db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, UUID.fromString(jwt.getSubject())).stream().findFirst()
                .orElseThrow(() -> new com.app.shared.NotFoundException("Employee profile required"));
        LocalDate end = to != null ? to : LocalDate.now(zone);
        LocalDate start = from != null ? from : end.withDayOfMonth(1);
        OffsetDateTime fromTs = start.atStartOfDay(zone).toOffsetDateTime();
        OffsetDateTime toTs = end.plusDays(1).atStartOfDay(zone).toOffsetDateTime();
        // How it was paid, and where that money stands, both come from the record that actually holds them: a card
        // intent, a cash collection in the ledger, or the order's own mode when the person paid at the counter as they
        // ordered. A cash order used to print "no method, unpaid" because only card intents were ever looked at.
        List<Row> rows = db.query("""
                select o.id, o.vendor_name, o.created_at, o.status, o.items_total, o.delivery_fee, o.company_subsidy,
                       o.employee_pays,
                       coalesce(
                         (select pi.provider from public.payment_intents pi
                           where pi.order_id = o.id and pi.tenant_id = o.tenant_id
                           order by pi.created_at desc limit 1),
                         (select 'CASH' from ledger.ledger_transactions t
                           where t.tenant_id = o.tenant_id and t.order_id = o.id and t.type = 'CASH_COLLECTION' limit 1),
                         o.payment_mode
                       ) as payment_method,
                       -- what is still owed on this order is the ledger's own balance, so a cash order that was paid
                       -- at the counter reads paid and one carried on the account reads unpaid, both without a guess
                       case
                         when o.status in ('CANCELLED','REJECTED') then o.payment_status
                         when coalesce(o.employee_pays, 0) <= 0 then 'PAID'
                         else case
                           when coalesce((select sum(e.amount) from ledger.ledger_entries e
                                           where e.tenant_id = o.tenant_id and e.order_id = o.id
                                             and e.account = 'EMPLOYEE_RECEIVABLE'), 0) <= 0 then 'PAID'
                           when coalesce((select sum(e.amount) from ledger.ledger_entries e
                                           where e.tenant_id = o.tenant_id and e.order_id = o.id
                                             and e.account = 'EMPLOYEE_RECEIVABLE'), 0) < o.employee_pays then 'PARTIALLY_PAID'
                           else 'UNPAID'
                         end
                       end as payment_status,
                       o.cancellation_reason
                  from ordering.orders o
                 where o.tenant_id = ? and o.employee_id = ? and o.created_at >= ? and o.created_at < ?
                 order by o.created_at desc
                """, (rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, OffsetDateTime.class),
                rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8),
                rs.getString(9), rs.getString(10), rs.getString(11)), tenant, employee, fromTs, toTs);
        // The totals are the money that stands: a cancelled or rejected order is listed, but it is not spending.
        BigDecimal orders = BigDecimal.ZERO, company = BigDecimal.ZERO, mine = BigDecimal.ZERO;
        for (Row r : rows) {
            if ("CANCELLED".equals(r.status()) || "REJECTED".equals(r.status())) continue;
            orders = orders.add(r.itemsTotal() == null ? BigDecimal.ZERO : r.itemsTotal())
                    .add(r.deliveryFee() == null ? BigDecimal.ZERO : r.deliveryFee());
            company = company.add(r.companySubsidy() == null ? BigDecimal.ZERO : r.companySubsidy());
            mine = mine.add(r.employeePays() == null ? BigDecimal.ZERO : r.employeePays());
        }
        return new Statement(start, end, rows, orders, company, mine);
    }
}
