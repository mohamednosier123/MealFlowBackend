package com.app.office;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the platform earned from Office Services, kept apart per side so it can be reported and settled separately. */
@RestController
@RequestMapping("/api/v1/office")
class OfficePlatformFeeController {

    record FeeView(UUID id, String side, String refType, UUID refId, BigDecimal baseAmount, BigDecimal rate, BigDecimal feeAmount, OffsetDateTime createdAt) {}

    record FeeReport(BigDecimal companyBase, BigDecimal companyFee, BigDecimal providerBase, BigDecimal providerFee, List<FeeView> rows) {}

    private final OfficeSupport s;
    private final JdbcTemplate db;

    OfficePlatformFeeController(OfficeSupport s, JdbcTemplate db) { this.s = s; this.db = db; }

    @GetMapping("/admin/platform-fees")
    FeeReport report(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                     @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        LocalDate start = from == null || from.isBlank() ? LocalDate.now().withDayOfMonth(1) : LocalDate.parse(from);
        LocalDate end = to == null || to.isBlank() ? LocalDate.now() : LocalDate.parse(to);
        List<FeeView> rows = db.query("select id,side,ref_type,ref_id,base_amount,rate,fee_amount,created_at from office.platform_fees "
                        + "where tenant_id=? and created_at >= ?::date and created_at < (?::date + 1) order by created_at desc",
                (rs, n) -> new FeeView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), (UUID) rs.getObject(4), OfficeSupport.money(rs.getBigDecimal(5)),
                        rs.getBigDecimal(6), OfficeSupport.money(rs.getBigDecimal(7)), rs.getObject(8, OffsetDateTime.class)),
                c.tenant(), start.toString(), end.toString());
        BigDecimal companyBase = sum(rows, "COMPANY", true), companyFee = sum(rows, "COMPANY", false);
        BigDecimal providerBase = sum(rows, "PROVIDER", true), providerFee = sum(rows, "PROVIDER", false);
        return new FeeReport(companyBase, companyFee, providerBase, providerFee, rows);
    }

    private BigDecimal sum(List<FeeView> rows, String side, boolean base) {
        return rows.stream().filter(r -> r.side().equals(side)).map(r -> base ? r.baseAmount() : r.feeAmount()).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
