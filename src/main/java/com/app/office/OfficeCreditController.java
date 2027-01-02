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

    /**
     * One line of the employee's account with the office boy. [source] says where the thing came from - the catalogue or
     * a request for something that was not in it - and nothing else about the line differs: same money, same states.
     */
    record CreditView(UUID id, UUID employeeId, String employeeName, UUID providerEmployeeId, String providerName, UUID orderId, UUID requestId,
                      String source, String title, BigDecimal amount, LocalDate dueDate, String status, OffsetDateTime paidAt, boolean overdue,
                      OffsetDateTime refundedAt, String refundReason, boolean refundDue) {}

    /**
     * What the person owes, said as the two different things it is. The office boy handed over his own money and is owed
     * it back in cash or at the end of the week; the company's account carries what was bought on the account and is
     * taken from the salary. One number called "outstanding" hid both, so a person could read 0.00 while the office
     * account still showed a balance. [outstanding] stays as their sum, for the screens that already read it.
     */
    record MyCredit(BigDecimal owedToOfficeBoy, BigDecimal owedOnCompanyAccount, BigDecimal outstanding,
                    LocalDate nextDueDate, List<CreditView> rows,
                    /** Money the office boy handed back for items that went back: his debt to me, not part of what I owe. */
                    BigDecimal refundedToMe) {}

    private final OfficeSupport s;
    private final JdbcTemplate db;

    OfficeCreditController(OfficeSupport s, JdbcTemplate db) { this.s = s; this.db = db; }

    private static final String SELECT = "select c.id,c.employee_id,e.full_name,c.provider_employee_id,p.full_name,c.order_id,c.amount,c.due_date,c.status,c.paid_at,"
            + "c.request_id,c.source,coalesce((select string_agg(i.name, ' + ' order by i.name) from office.order_items i where i.order_id=c.order_id),"
            + "(select r.name from office.requests r where r.id=c.request_id)),"
            + "c.refunded_at,c.refund_reason,"
            + "(select r.status from office.requests r where r.id=c.request_id),"
            + "(select o.status from office.orders o where o.id=c.order_id) "
            + "from office.provider_credit c join company.employees e on e.id=c.employee_id join company.employees p on p.id=c.provider_employee_id ";

    private CreditView row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        LocalDate due = rs.getObject(8, LocalDate.class);
        String status = rs.getString(9);
        boolean overdue = "DUE".equals(status) && due != null && due.isBefore(LocalDate.now());
        String source = rs.getString(12);
        String sourceStatus = rs.getString(16) != null ? rs.getString(16) : rs.getString(17);
        // The office boy has the money and the thing never happened: this is the one row he still has to answer for, so
        // it is named as such instead of sitting in the paid pile looking finished.
        boolean refundDue = "PAID".equals(status) && CLOSED.contains(sourceStatus);
        return new CreditView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), (UUID) rs.getObject(4), rs.getString(5), (UUID) rs.getObject(6),
                (UUID) rs.getObject(11), source, rs.getString(13),
                OfficeSupport.money(rs.getBigDecimal(7)), due, status, rs.getObject(10, OffsetDateTime.class), overdue,
                rs.getObject(14, OffsetDateTime.class), rs.getString(15), refundDue);
    }

    /** A thing that did not happen: the money taken for it belongs back with the person who paid it. */
    private static final java.util.Set<String> CLOSED = java.util.Set.of("CANCELLED", "REJECTED", "UNAVAILABLE", "RETURNED");

    /**
     * Lifting the week's block for one person, for an administrator, with the reason on record. It covers both sides of
     * the same debt: the office boy's late week and a buffet week that is past its date.
     */
    record WaiverRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 300) String reason) {}

    @org.springframework.web.bind.annotation.PostMapping("/admin/waive-week-block/{employeeId}")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    @org.springframework.transaction.annotation.Transactional
    java.util.Map<String, Object> waiveWeekBlock(@org.springframework.web.bind.annotation.PathVariable UUID employeeId,
                                                 @jakarta.validation.Valid @org.springframework.web.bind.annotation.RequestBody WaiverRequest r,
                                                 @org.springframework.security.core.annotation.AuthenticationPrincipal Jwt jwt) {
        var c = s.admin(jwt, (org.springframework.security.core.Authentication) org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());
        s.waiveWeekBlock(c.tenant(), employeeId, c.userId(), r.reason().trim());
        s.audit.record(c.userId(), "OFFICE_WEEK_BLOCK_WAIVED", "EMPLOYEE", employeeId.toString(),
                "{\"reason\":\"" + r.reason().trim().replace("\"", "'") + "\"}");
        return java.util.Map.of("employeeId", employeeId.toString(), "lateWeekCash", s.lateWeekCash(c.tenant(), employeeId));
    }

    /** The employee's own side: what I owe the office boy, and when it is due. */
    @GetMapping("/credit/me")
    MyCredit mine(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        List<CreditView> rows = db.query(SELECT + "where c.tenant_id=? and c.employee_id=? order by c.status,c.due_date desc", this::row, c.tenant(), c.employeeId());
        BigDecimal toOfficeBoy = rows.stream().filter(r -> r.status().equals("DUE")).map(CreditView::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        // The company's side is the ledger balance of the office account: what is charged and not paid yet. Never negative
        // here - a credit balance is the person's, and it is not a debt to be summed with the other one.
        BigDecimal onCompanyAccount = s.balance(c.tenant(), c.employeeId()).max(BigDecimal.ZERO);
        LocalDate next = rows.stream().filter(r -> r.status().equals("DUE")).map(CreditView::dueDate).min(LocalDate::compareTo).orElse(null);
        // The same rows the office boy's screen adds up: one number on both sides, so the two accounts close together.
        BigDecimal back = rows.stream().filter(r -> "REFUNDED".equals(r.status())).map(CreditView::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new MyCredit(OfficeSupport.money(toOfficeBoy), OfficeSupport.money(onCompanyAccount),
                OfficeSupport.money(toOfficeBoy.add(onCompanyAccount)), next, rows, OfficeSupport.money(back));
    }

    /** The office boy's side: who owes him, and who is late. An administrator sees every office boy. */
    @GetMapping("/provider/credit")
    List<CreditView> provider(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        return c.admin()
                ? db.query(SELECT + "where c.tenant_id=? order by c.status,c.due_date", this::row, c.tenant())
                : db.query(SELECT + "where c.tenant_id=? and c.provider_employee_id=? order by c.status,c.due_date", this::row, c.tenant(), c.employeeId());
    }

    /** What the office boy has given back to employees, and to whom: the mirror of refundedToMe, from the same rows. */
    record RefundedToEmployees(BigDecimal total, int count, List<CreditView> rows) {}

    @GetMapping("/provider/credit/refunded")
    RefundedToEmployees refunded(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        List<CreditView> rows = c.admin()
                ? db.query(SELECT + "where c.tenant_id=? and c.status='REFUNDED' order by c.refunded_at desc", this::row, c.tenant())
                : db.query(SELECT + "where c.tenant_id=? and c.provider_employee_id=? and c.status='REFUNDED' order by c.refunded_at desc",
                        this::row, c.tenant(), c.employeeId());
        BigDecimal total = rows.stream().map(CreditView::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new RefundedToEmployees(OfficeSupport.money(total), rows.size(), rows);
    }

    /**
     * The office boy's whole position in one place: what is still owed to him split the way it is collected (cash now,
     * the week's credit at the end of the week), what is on the company's salary tab, what is already in his hand, and
     * what he has given back. One row of numbers, so no two screens can disagree about the same money.
     */
    record ProviderSummary(BigDecimal cash, BigDecimal week, BigDecimal salaryDeferred, BigDecimal owedTotal,
                           BigDecimal inHand, BigDecimal givenBack) {}

    @GetMapping("/provider/summary")
    ProviderSummary summary(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        // An administrator reads the whole office; the office boy reads his own column.
        String scope = c.admin() ? "" : " and c.provider_employee_id=?";
        Object[] args = c.admin() ? new Object[]{c.tenant()} : new Object[]{c.tenant(), c.employeeId()};
        var row = db.query("select "
                        + "coalesce(sum(case when c.status='DUE' and coalesce(o.payment_method,r.payment_method)='CASH' then c.amount end),0) cash, "
                        + "coalesce(sum(case when c.status='DUE' and coalesce(o.payment_method,r.payment_method)='CREDIT_WEEK' then c.amount end),0) week, "
                        + "coalesce(sum(case when c.status='DUE' then c.amount end),0) owed, "
                        + "coalesce(sum(case when c.status='PAID' then c.amount end),0) in_hand, "
                        + "coalesce(sum(case when c.status='REFUNDED' then c.amount end),0) given_back "
                        + "from office.provider_credit c left join office.orders o on o.id=c.order_id left join office.requests r on r.id=c.request_id "
                        + "where c.tenant_id=?" + scope,
                (rs, n) -> new BigDecimal[]{rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5)},
                args).stream().findFirst().orElse(new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
        // The salary tab is the company's, collected through him: kept as its own number, never added to his own money.
        // The company tab is the same ledger the employee's own account reads: summed per person, and only the people
        // who owe something, so one person's credit balance does not hide another's debt.
        BigDecimal salary = db.queryForObject("select coalesce(sum(greatest(bal,0)),0) from ("
                        + "select coalesce((select sum(l.amount) from office.ledger_entries l where l.tenant_id=e.tenant_id and l.employee_id=e.id),0) bal "
                        + "from company.employees e where e.tenant_id=?) t",
                BigDecimal.class, c.tenant());
        BigDecimal cash = OfficeSupport.money(row[0]), week = OfficeSupport.money(row[1]);
        BigDecimal salaryTab = OfficeSupport.money(salary == null ? BigDecimal.ZERO : salary);
        // Everything owed to him in the end: the cash and the week he collected against, and the salary tab he is the one
        // who collects. The three parts add up to the total by construction, so the screen can never show a total that
        // its own parts contradict.
        return new ProviderSummary(cash, week, salaryTab, OfficeSupport.money(cash.add(week).add(salaryTab)),
                OfficeSupport.money(row[3]), OfficeSupport.money(row[4]));
    }

    record ReimbursementView(UUID id, UUID providerEmployeeId, String providerName, UUID requestId, BigDecimal amount, String status, OffsetDateTime createdAt, OffsetDateTime settledAt) {}

    /** What the company owes the office boy for free items he bought himself. */
    @GetMapping("/provider/reimbursements")
    List<ReimbursementView> reimbursements(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        String sql = "select r.id,r.provider_employee_id,p.full_name,r.request_id,r.amount,r.status,r.created_at,r.settled_at from office.provider_reimbursements r "
                + "join company.employees p on p.id=r.provider_employee_id where r.tenant_id=? ";
        return c.admin()
                ? db.query(sql + "order by r.status,r.created_at", this::reimbursement, c.tenant())
                : db.query(sql + "and r.provider_employee_id=? order by r.status,r.created_at", this::reimbursement, c.tenant(), c.employeeId());
    }

    /** The administrator paid him back: the office boy is told, and the row leaves the owed list. */
    @PostMapping("/admin/reimbursements/{id}/settled")
    @Transactional
    ReimbursementView settle(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        var row = db.query("select provider_employee_id,status,amount from office.provider_reimbursements where tenant_id=? and id=? for update",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getString(2), rs.getBigDecimal(3)}, c.tenant(), id)
                .stream().findFirst().orElseThrow(() -> new com.app.shared.NotFoundException("Reimbursement not found"));
        if (!"DUE".equals(row[1])) throw new com.app.shared.ConflictException("ALREADY_SETTLED");
        db.update("update office.provider_reimbursements set status='SETTLED',settled_at=now(),settled_by=? where tenant_id=? and id=?", c.userId(), c.tenant(), id);
        s.audit(c, "OFFICE_REIMBURSEMENT_SETTLED", "OFFICE_REIMBURSEMENT", id, "{\"amount\":\"" + ((BigDecimal) row[2]).toPlainString() + "\"}");
        s.notify(c.tenant(), List.of((UUID) row[0]), "The company paid you back", "الشركة رجعتلك فلوس الطلب",
                ((BigDecimal) row[2]).toPlainString() + " EGP", ((BigDecimal) row[2]).toPlainString() + " جنيه", "OFFICE_REIMBURSEMENT", id);
        return db.query("select r.id,r.provider_employee_id,p.full_name,r.request_id,r.amount,r.status,r.created_at,r.settled_at from office.provider_reimbursements r "
                        + "join company.employees p on p.id=r.provider_employee_id where r.tenant_id=? and r.id=?", this::reimbursement, c.tenant(), id)
                .stream().findFirst().orElseThrow(() -> new com.app.shared.NotFoundException("Reimbursement not found"));
    }

    private ReimbursementView reimbursement(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new ReimbursementView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), (UUID) rs.getObject(4), OfficeSupport.money(rs.getBigDecimal(5)),
                rs.getString(6), rs.getObject(7, OffsetDateTime.class), rs.getObject(8, OffsetDateTime.class));
    }

    /**
     * The money comes back to the person it was taken from, and he is the one who says so. He paid the office boy in cash
     * for something the catalogue did not have; the request was then cancelled, so nothing was ever delivered and the
     * money in the office boy's pocket is not his. The confirmation is the payer's - the same rule as everywhere else:
     * the one who hands money over is the one who says he got it back - and an administrator or finance can record it
     * when the two of them disagree. The row keeps its history instead of being deleted, so his statement and the office
     * boy's account both still show what happened and who said so.
     */
    record RefundCreditRequest(@jakarta.validation.constraints.Size(max = 300) String reason) {}

    @PostMapping("/credit/{id}/refund")
    @Transactional
    CreditView refund(@PathVariable UUID id, @org.springframework.web.bind.annotation.RequestBody(required = false) RefundCreditRequest r,
                      @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        var row = db.query("select employee_id,provider_employee_id,status,amount,request_id,order_id from office.provider_credit where tenant_id=? and id=? for update",
                        (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getBigDecimal(4),
                                rs.getObject(5, UUID.class), rs.getObject(6, UUID.class)},
                        c.tenant(), id)
                .stream().findFirst().orElseThrow(() -> new com.app.shared.NotFoundException("Credit not found"));
        UUID employee = (UUID) row[0];
        // The money was his: he says he got it back. An administrator or finance can record the same fact for him.
        if (!c.finance() && !employee.equals(c.employeeId())) throw new com.app.shared.NotFoundException("Credit not found");
        String status = (String) row[2];
        if ("DUE".equals(status))
            throw new com.app.shared.ConflictException("CREDIT_NOT_PAID: no money was ever collected for this, so there is nothing to give back");
        if ("REFUNDED".equals(status))
            throw new com.app.shared.ConflictException("ALREADY_REFUNDED: this money was already given back");
        String sourceStatus = row[4] != null
                ? db.queryForObject("select status from office.requests where tenant_id=? and id=?", String.class, c.tenant(), (UUID) row[4])
                : db.queryForObject("select status from office.orders where tenant_id=? and id=?", String.class, c.tenant(), (UUID) row[5]);
        if (!CLOSED.contains(sourceStatus))
            throw new com.app.shared.ConflictException("NOT_CLOSED: the thing was not cancelled (it is " + sourceStatus + "), so the money is still owed");
        String reason = r == null || r.reason() == null || r.reason().isBlank() ? null : r.reason().trim();
        db.update("update office.provider_credit set status='REFUNDED',refunded_at=now(),refunded_by=?,refund_reason=? where tenant_id=? and id=?",
                c.userId(), reason, c.tenant(), id);
        String amount = ((BigDecimal) row[3]).toPlainString();
        s.audit(c, "OFFICE_PROVIDER_CREDIT_REFUNDED", "OFFICE_CREDIT", id,
                "{\"amount\":\"" + amount + "\",\"reason\":\"" + (reason == null ? "" : reason.replace("\"", "'")) + "\"}");
        // He is told, because the money leaving his pocket is his to know about.
        s.notify(c.tenant(), List.of((UUID) row[1]), "The money went back", "الفلوس رجعت للموظف",
                amount + " EGP" + (reason == null ? "" : " - " + reason), amount + " جنيه" + (reason == null ? "" : " - " + reason), "OFFICE_CREDIT", id);
        return db.query(SELECT + "where c.tenant_id=? and c.id=?", this::row, c.tenant(), id).stream().findFirst()
                .orElseThrow(() -> new com.app.shared.NotFoundException("Credit not found"));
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
        // Confirming the same money twice is not a second fact: the row is already paid and the call is refused, the same
        // way every other impossible move in this system is. The app keeps its button shut, so nobody reads this as a
        // mistake they made.
        if (!"DUE".equals(row[2])) throw new com.app.shared.ConflictException("ALREADY_PAID: this payment was already recorded");
        db.update("update office.provider_credit set status='PAID',paid_at=now(),recorded_by=? where tenant_id=? and id=?", c.userId(), c.tenant(), id);
        s.audit(c, "OFFICE_PROVIDER_CREDIT_PAID", "OFFICE_CREDIT", id, "{\"amount\":\"" + ((BigDecimal) row[3]).toPlainString() + "\"}");
        s.notify(c.tenant(), List.of((UUID) row[0]), "Payment received", "تم استلام الدفعة",
                ((BigDecimal) row[3]).toPlainString() + " EGP", ((BigDecimal) row[3]).toPlainString() + " جنيه", "OFFICE_CREDIT", id);
        return db.query(SELECT + "where c.tenant_id=? and c.id=?", this::row, c.tenant(), id).stream().findFirst()
                .orElseThrow(() -> new com.app.shared.NotFoundException("Credit not found"));
    }
}
