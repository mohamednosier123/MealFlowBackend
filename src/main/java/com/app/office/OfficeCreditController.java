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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What an employee owes the office boy, kept apart from the company tab: a cash order is recorded as already paid, a credit
 * order carries a due date, and the office boy marks it paid when he gets the money.
 */
@RestController
@RequestMapping("/api/v1/office")
class OfficeCreditController {

    record CreditView(UUID id, UUID employeeId, String employeeName, UUID providerEmployeeId, String providerName, UUID orderId,
                      BigDecimal amount, LocalDate dueDate, String status, OffsetDateTime paidAt, boolean overdue) {}

    record MyCredit(BigDecimal outstanding, LocalDate nextDueDate, List<CreditView> rows) {}

    private final OfficeSupport s;
    private final JdbcTemplate db;

    OfficeCreditController(OfficeSupport s, JdbcTemplate db) { this.s = s; this.db = db; }

    private static final String SELECT = "select c.id,c.employee_id,e.full_name,c.provider_employee_id,p.full_name,c.order_id,c.amount,c.due_date,c.status,c.paid_at "
            + "from office.provider_credit c join company.employees e on e.id=c.employee_id join company.employees p on p.id=c.provider_employee_id ";

    private CreditView row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        LocalDate due = rs.getObject(8, LocalDate.class);
        String status = rs.getString(9);
        boolean overdue = "DUE".equals(status) && due != null && due.isBefore(LocalDate.now());
        return new CreditView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), (UUID) rs.getObject(4), rs.getString(5), (UUID) rs.getObject(6),
                OfficeSupport.money(rs.getBigDecimal(7)), due, status, rs.getObject(10, OffsetDateTime.class), overdue);
    }

    /** The employee's own side: what I owe the office boy, and when it is due. */
    @GetMapping("/credit/me")
    MyCredit mine(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        List<CreditView> rows = db.query(SELECT + "where c.tenant_id=? and c.employee_id=? order by c.status,c.due_date desc", this::row, c.tenant(), c.employeeId());
        BigDecimal outstanding = rows.stream().filter(r -> r.status().equals("DUE")).map(CreditView::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        LocalDate next = rows.stream().filter(r -> r.status().equals("DUE")).map(CreditView::dueDate).min(LocalDate::compareTo).orElse(null);
        return new MyCredit(OfficeSupport.money(outstanding), next, rows);
    }

    /** The office boy's side: who owes him, and who is late. An administrator sees every office boy. */
    @GetMapping("/provider/credit")
    List<CreditView> provider(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        return c.admin()
                ? db.query(SELECT + "where c.tenant_id=? order by c.status,c.due_date", this::row, c.tenant())
                : db.query(SELECT + "where c.tenant_id=? and c.provider_employee_id=? order by c.status,c.due_date", this::row, c.tenant(), c.employeeId());
    }

    /** The office boy got the money: the employee is told straight away and the balance moves. */
    @PostMapping("/provider/credit/{id}/paid")
    @Transactional
    CreditView markPaid(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var row = db.query("select employee_id,provider_employee_id,status,amount from office.provider_credit where tenant_id=? and id=? for update",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getBigDecimal(4)}, c.tenant(), id)
                .stream().findFirst().orElseThrow(() -> new com.app.shared.NotFoundException("Credit not found"));
        if (!c.admin() && !c.employeeId().equals((UUID) row[1])) throw new com.app.shared.NotFoundException("Credit not found");
        if (!"DUE".equals(row[2])) throw new com.app.shared.ConflictException("ALREADY_PAID");
        db.update("update office.provider_credit set status='PAID',paid_at=now(),recorded_by=? where tenant_id=? and id=?", c.userId(), c.tenant(), id);
        s.audit(c, "OFFICE_PROVIDER_CREDIT_PAID", "OFFICE_CREDIT", id, "{\"amount\":\"" + ((BigDecimal) row[3]).toPlainString() + "\"}");
        s.notify(c.tenant(), List.of((UUID) row[0]), "Payment received", "تم استلام الدفعة",
                ((BigDecimal) row[3]).toPlainString() + " EGP", ((BigDecimal) row[3]).toPlainString() + " جنيه", "OFFICE_CREDIT", id);
        return db.query(SELECT + "where c.tenant_id=? and c.id=?", this::row, c.tenant(), id).stream().findFirst()
                .orElseThrow(() -> new com.app.shared.NotFoundException("Credit not found"));
    }
}
