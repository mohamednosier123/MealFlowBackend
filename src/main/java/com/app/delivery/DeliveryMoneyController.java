package com.app.delivery;

import com.app.delivery.application.DeliveryModeService;
import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
 * The delivery money, seen from both ends: the company chooses who delivers, and the driver sees what he is owed
 * for the deliveries he made while an administrator sees every driver's.
 */
@RestController
@RequestMapping("/api/v1")
class DeliveryMoneyController {

    private final JdbcTemplate db;
    private final DeliveryModeService modes;

    DeliveryMoneyController(JdbcTemplate db, DeliveryModeService modes) {
        this.db = db;
        this.modes = modes;
    }

    record DeliverySettings(String mode) {}
    record ModeRequest(@NotBlank String mode) {}
    record EarningView(UUID id, UUID deliveryId, UUID orderId, String vendorName, UUID driverUserId, String driverName,
                       BigDecimal amount, String currency, String status, OffsetDateTime createdAt, OffsetDateTime paidAt) {}
    record EarningsSummary(BigDecimal total, BigDecimal unpaid, BigDecimal paid, int count, List<EarningView> items) {}

    @GetMapping("/company/delivery-settings")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    DeliverySettings settings() {
        return new DeliverySettings(modes.mode(TenantContext.require()).name());
    }

    @PutMapping("/company/delivery-settings")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    DeliverySettings setSettings(@Valid @RequestBody ModeRequest r) {
        DeliveryModeService.DeliveryMode mode;
        try {
            mode = DeliveryModeService.DeliveryMode.valueOf(r.mode().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("mode must be VENDOR or COMPANY_DRIVER");
        }
        return new DeliverySettings(modes.setMode(TenantContext.require(), mode).name());
    }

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
