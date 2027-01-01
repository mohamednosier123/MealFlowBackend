package com.app.delivery;

import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/**
 * The delivery money: the driver sees what he is owed for the deliveries he made, and the administrator sees
 * every driver's. Who delivers is the restaurant's decision, not a company setting.
 */
@RestController
@RequestMapping("/api/v1")
class DeliveryMoneyController {

    private final JdbcTemplate db;

    DeliveryMoneyController(JdbcTemplate db) {
        this.db = db;
    }

    record EarningView(UUID id, UUID deliveryId, UUID orderId, String vendorName, UUID driverUserId, String driverName,
                       BigDecimal amount, String currency, String status, OffsetDateTime createdAt, OffsetDateTime paidAt) {}
    record EarningsSummary(BigDecimal total, BigDecimal unpaid, BigDecimal paid, int count, List<EarningView> items) {}

    /** The driver's own statement: what each delivery paid him and what is still owed. */
    @GetMapping("/driver/earnings")
    @PreAuthorize("hasRole('DRIVER')")
    EarningsSummary mine(@AuthenticationPrincipal Jwt jwt) {
        return summary(TenantContext.require(), UUID.fromString(jwt.getSubject()));
    }

    /** Every driver's money, for the administrator who pays it. */
    @GetMapping("/driver-earnings")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    EarningsSummary all(@RequestParam(required = false) UUID driverUserId) {
        return summary(TenantContext.require(), driverUserId);
    }

    private EarningsSummary summary(UUID tenant, UUID driverUserId) {
        String sql = """
            select e.id,e.delivery_id,e.order_id,coalesce(o.vendor_name,'-') vendor_name,e.driver_user_id,
                   coalesce(emp.full_name,'-') driver_name,e.amount,e.currency,e.status,e.created_at,e.paid_at
              from delivery.driver_earnings e
              left join ordering.orders o on o.id=e.order_id and o.tenant_id=e.tenant_id
              left join company.employees emp on emp.id=e.driver_employee_id and emp.tenant_id=e.tenant_id
             where e.tenant_id=?""" + (driverUserId == null ? "" : " and e.driver_user_id=?") + """
             order by e.created_at desc limit 500
            """;
        Object[] args = driverUserId == null ? new Object[]{tenant} : new Object[]{tenant, driverUserId};
        List<EarningView> items = db.query(sql, (rs, n) -> new EarningView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getString(4), rs.getObject(5, UUID.class), rs.getString(6), rs.getBigDecimal(7),
                rs.getString(8), rs.getString(9), rs.getObject(10, OffsetDateTime.class), rs.getObject(11, OffsetDateTime.class)), args);
        BigDecimal total = BigDecimal.ZERO, unpaid = BigDecimal.ZERO, paid = BigDecimal.ZERO;
        for (EarningView e : items) {
            BigDecimal amount = e.amount() == null ? BigDecimal.ZERO : e.amount();
            total = total.add(amount);
            if ("PAID".equals(e.status())) paid = paid.add(amount);
            else unpaid = unpaid.add(amount);
        }
        return new EarningsSummary(total, unpaid, paid, items.size(), items);
    }
}
