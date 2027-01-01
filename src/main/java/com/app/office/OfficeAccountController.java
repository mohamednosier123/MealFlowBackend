package com.app.office;

import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The employee tab. Everything here is read from, or appended to, the ledger: there is no balance column to drift out of step.
 * Money only comes in through a payment recorded by office staff (an employee cannot mark their own debt as paid).
 */
@RestController
@RequestMapping("/api/v1/office")
class OfficeAccountController {

    record AccountView(UUID employeeId, String employeeName, BigDecimal balance, BigDecimal totalPurchases, BigDecimal totalPaid, BigDecimal totalRefunded, BigDecimal remaining,
                       BigDecimal overdue, BigDecimal creditLimit, BigDecimal availableCredit, BigDecimal exposure, LocalDate periodStart, LocalDate periodEnd, String settlementPeriod) {}
    record EntryView(UUID id, String kind, BigDecimal amount, String refType, UUID refId, String memo, OffsetDateTime at) {}
    record StatementView(String period, LocalDate start, LocalDate end, BigDecimal openingBalance, BigDecimal charges, BigDecimal payments, BigDecimal refunds, BigDecimal closingBalance,
                         BigDecimal outstandingFromPeriod, List<EntryView> entries) {}
    record PaymentRequest(@NotNull @Positive @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal amount, @NotBlank String method, @Size(max = 180) String reference, @NotBlank @Size(max = 100) String idempotencyKey) {}
    record PaymentView(UUID paymentId, BigDecimal amount, boolean replay, BigDecimal balanceAfter) {}
    /** Named apart from the payment module\'s RefundRequest: two records with one name left the OpenAPI document describing
     * this body with the other one, and a client following the document sent no idempotency key and got a 400. */
    record OfficeRefundRequest(@jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal amount, @NotBlank @Size(max = 300) String reason, @NotBlank @Size(max = 100) String idempotencyKey, Boolean restock) {}
    record RefundView(UUID entryId, BigDecimal amount, BigDecimal balanceAfter) {}
    record AccountRow(UUID employeeId, String fullName, BigDecimal balance, BigDecimal overdue) {}
    record SettlementRow(UUID employeeId, String fullName, BigDecimal charged, BigDecimal paid, BigDecimal refunded, BigDecimal balance) {}
    record SettlementView(String period, LocalDate start, LocalDate end, BigDecimal totalCharged, BigDecimal totalPaid, BigDecimal totalOutstanding, List<SettlementRow> employees) {}

    private final OfficeSupport s;
    private final JdbcTemplate db;
    private final ZoneId zone;

    OfficeAccountController(OfficeSupport s, JdbcTemplate db, @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.s = s;
        this.db = db;
        this.zone = ZoneId.of(zone);
    }

    // ---- the employee's own tab

    @GetMapping("/account")
    AccountView account(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        return accountOf(c.tenant(), c.employeeId());
    }

    @GetMapping("/account/transactions")
    List<EntryView> transactions(@RequestParam(defaultValue = "100") int limit, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        return entries(c.tenant(), c.employeeId(), null, null, Math.min(Math.max(limit, 1), 500));
    }

    @GetMapping("/account/statements")
    StatementView statement(@RequestParam(required = false) String period, @RequestParam(required = false) LocalDate date, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        return statementOf(c.tenant(), c.employeeId(), period, date);
    }

    // ---- office staff: balances, collections, statements

    @GetMapping("/provider/accounts")
    List<AccountRow> accounts(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var settings = s.settings(c.tenant());
        LocalDate periodStart = OfficeRules.period(settings.period(), settings.weekStart(), LocalDate.now(zone)).start();
        String visible = c.admin() ? "true" : "(exists (select 1 from office.orders o where o.tenant_id=e.tenant_id and o.employee_id=e.id and " + OfficeSupport.providerSees("o") + ") "
                + "or exists (select 1 from office.requests o where o.tenant_id=e.tenant_id and o.employee_id=e.id and " + OfficeSupport.providerSees("o") + "))";
        Object[] args = c.admin() ? new Object[]{c.tenant()} : new Object[]{c.tenant(), c.employeeId(), c.employeeId(), c.employeeId(), c.employeeId()};
        List<AccountRow> rows = db.query("select e.id,e.full_name,coalesce((select sum(amount) from office.ledger_entries l where l.tenant_id=e.tenant_id and l.employee_id=e.id),0) from company.employees e "
                + "where e.tenant_id=? and " + visible + " order by 3 desc, 2", (rs, n) -> new AccountRow((UUID) rs.getObject(1), rs.getString(2), OfficeSupport.money(rs.getBigDecimal(3)), BigDecimal.ZERO), args);
        return rows.stream().map(r -> new AccountRow(r.employeeId(), r.fullName(), r.balance(), overdue(c.tenant(), r.employeeId(), periodStart))).toList();
    }

    @GetMapping("/accounts/{employeeId}")
    AccountView accountForStaff(@PathVariable UUID employeeId, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        requireVisible(c, employeeId);
        return accountOf(c.tenant(), employeeId);
    }

    @GetMapping("/accounts/{employeeId}/statements")
    StatementView statementForStaff(@PathVariable UUID employeeId, @RequestParam(required = false) String period, @RequestParam(required = false) LocalDate date, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        requireVisible(c, employeeId);
        return statementOf(c.tenant(), employeeId, period, date);
    }

    /** Cash or transfer received from the employee. The same idempotency key can be sent again safely. */
    @PostMapping("/accounts/{employeeId}/payments")
    @Transactional
    PaymentView collect(@PathVariable UUID employeeId, @Valid @RequestBody PaymentRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        requireVisible(c, employeeId);
        String method = r.method().toUpperCase();
        if (!List.of("CASH", "TRANSFER").contains(method)) throw new DomainException("PAYMENT_METHOD_INVALID: use CASH or TRANSFER");
        // The amount as typed is checked before it is rounded: 0.001 is refused for having three decimals, not with
        // "must be more than zero", which is not true about it.
        java.math.BigDecimal amount = com.app.shared.Money.typed(r.amount(), "the payment amount");
        if (amount.signum() <= 0) throw new DomainException("PAYMENT_INVALID: the amount must be more than zero");
        var result = s.recordPayment(c.tenant(), employeeId, amount, method, c.userId(), r.reference(), "collect:" + r.idempotencyKey().trim(), null);
        if (!result.replay()) {
            s.audit(c, "OFFICE_PAYMENT_RECORDED", "EMPLOYEE", employeeId, "{\"amount\":\"" + amount.toPlainString() + "\",\"method\":\"" + method + "\"}");
            s.notify(c.tenant(), List.of(employeeId), "Payment received", "تم استلام دفعتك", amount.toPlainString() + " EGP", amount.toPlainString() + " جنيه", "OFFICE_ACCOUNT", employeeId);
        }
        return new PaymentView(result.paymentId(), result.amount(), result.replay(), OfficeSupport.money(s.balance(c.tenant(), employeeId)));
    }

    // ---- refunds: a separate negative entry that points at the charge it reverses

    @PostMapping("/admin/orders/{id}/refund")
    @Transactional
    RefundView refundOrder(@PathVariable UUID id, @Valid @RequestBody OfficeRefundRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = refunder(jwt, auth);
        UUID employee = db.query("select employee_id from office.orders where tenant_id=? and id=?", (rs, n) -> (UUID) rs.getObject(1), c.tenant(), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Order not found"));
        RefundView v = refund(c, employee, "order:" + id + ":charge", "ORDER", id, r);
        if (Boolean.TRUE.equals(r.restock()) && v != null) {
            db.query("select product_id,quantity from office.order_items where order_id=?", (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getInt(2)}, id)
                    .forEach(i -> s.restoreStock(c.tenant(), (UUID) i[0], (Integer) i[1], "REFUND_RESTORE", "ORDER", id, c.userId()));
        }
        return v;
    }

    @PostMapping("/admin/requests/{id}/refund")
    @Transactional
    RefundView refundRequest(@PathVariable UUID id, @Valid @RequestBody OfficeRefundRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = refunder(jwt, auth);
        UUID employee = db.query("select employee_id from office.requests where tenant_id=? and id=?", (rs, n) -> (UUID) rs.getObject(1), c.tenant(), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Request not found"));
        return refund(c, employee, "request:" + id + ":charge", "REQUEST", id, r);
    }

    private OfficeSupport.Caller refunder(Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        if (!c.finance()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "Only administrators and finance can refund");
        return c;
    }

    private RefundView refund(OfficeSupport.Caller c, UUID employee, String chargeKey, String refType, UUID refId, OfficeRefundRequest r) {
        s.lockAccount(c.tenant(), employee);
        String key = "refund:" + r.idempotencyKey().trim();
        var again = db.query("select id,amount from office.ledger_entries where tenant_id=? and idempotency_key=?", (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getBigDecimal(2)}, c.tenant(), key);
        if (!again.isEmpty()) return new RefundView((UUID) again.get(0)[0], OfficeSupport.money(((BigDecimal) again.get(0)[1]).negate()), OfficeSupport.money(s.balance(c.tenant(), employee)));
        var charge = db.query("select id,amount from office.ledger_entries where tenant_id=? and idempotency_key=?", (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getBigDecimal(2)}, c.tenant(), chargeKey)
                .stream().findFirst().orElseThrow(() -> {
                    // The money may never have touched the company account: a request paid on the office boy's credit was
                    // taken off the person's credit, not charged here. Saying "never charged" hid where the money went.
                    Integer onCredit = "REQUEST".equals(refType)
                            ? db.queryForObject("select count(*) from office.provider_credit where tenant_id=? and request_id=? and source='REQUEST'", Integer.class, c.tenant(), refId)
                            : 0;
                    if (onCredit != null && onCredit > 0)
                        throw new ConflictException("REFUND_VIA_CREDIT: this request was paid on the office boy's credit, "
                                + "so the money is in that credit and not in the company account; settle it from the credit, "
                                + "not as an account refund");
                    throw new ConflictException("NOTHING_TO_REFUND: this was never charged (only delivered orders and requests are)");
                });
        UUID chargeId = (UUID) charge[0];
        BigDecimal refunded = db.queryForObject("select coalesce(-sum(amount),0) from office.ledger_entries where reverses_entry_id=? and kind='REFUND'", BigDecimal.class, chargeId);
        BigDecimal room = ((BigDecimal) charge[1]).subtract(refunded);
        BigDecimal amount = OfficeSupport.money(r.amount() == null ? room : r.amount());
        if (amount.signum() <= 0 || amount.compareTo(room) > 0) throw new ConflictException("REFUND_EXCEEDS_CHARGE: at most " + OfficeSupport.money(room).toPlainString() + " can still be refunded");
        UUID entry = UUID.randomUUID();
        db.update("insert into office.ledger_entries(id,tenant_id,employee_id,kind,amount,ref_type,ref_id,reverses_entry_id,idempotency_key,memo,created_by) values (?,?,?,'REFUND',?,?,?,?,?,?,?)",
                entry, c.tenant(), employee, amount.negate(), refType, refId, chargeId, key, r.reason(), c.userId());
        s.audit(c, "OFFICE_REFUND", "EMPLOYEE", employee, "{\"amount\":\"" + amount.toPlainString() + "\",\"ref\":\"" + refType + ":" + refId + "\"}");
        s.notify(c.tenant(), List.of(employee), "Refund recorded", "تم تسجيل استرداد", amount.toPlainString() + " EGP", amount.toPlainString() + " جنيه", "OFFICE_ACCOUNT", employee);
        return new RefundView(entry, amount, OfficeSupport.money(s.balance(c.tenant(), employee)));
    }

    // ---- company settlement overview

    @GetMapping("/admin/settlements")
    SettlementView settlements(@RequestParam(required = false) String period, @RequestParam(required = false) LocalDate date, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        if (!c.finance()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "Administrators and finance only");
        var settings = s.settings(c.tenant());
        String kind = period == null || period.isBlank() ? settings.period() : period.toUpperCase();
        var p = OfficeRules.period(kind, settings.weekStart(), date == null ? LocalDate.now(zone) : date);
        OffsetDateTime from = p.start().atStartOfDay(zone).toOffsetDateTime(), to = p.end().plusDays(1).atStartOfDay(zone).toOffsetDateTime();
        List<SettlementRow> rows = db.query("select e.id,e.full_name,"
                        + "coalesce(sum(case when l.kind='CHARGE' and l.created_at>=? and l.created_at<? then l.amount end),0),"
                        + "coalesce(-sum(case when l.kind='PAYMENT' and l.created_at>=? and l.created_at<? then l.amount end),0),"
                        + "coalesce(-sum(case when l.kind='REFUND' and l.created_at>=? and l.created_at<? then l.amount end),0),"
                        + "coalesce(sum(l.amount),0) from company.employees e join office.ledger_entries l on l.employee_id=e.id and l.tenant_id=e.tenant_id where e.tenant_id=? group by e.id,e.full_name "
                        + "having coalesce(sum(l.amount),0) <> 0 or coalesce(sum(case when l.created_at>=? and l.created_at<? then 1 end),0) > 0 order by 6 desc, 2",
                (rs, n) -> new SettlementRow((UUID) rs.getObject(1), rs.getString(2), OfficeSupport.money(rs.getBigDecimal(3)), OfficeSupport.money(rs.getBigDecimal(4)), OfficeSupport.money(rs.getBigDecimal(5)),
                        OfficeSupport.money(rs.getBigDecimal(6))), from, to, from, to, from, to, c.tenant(), from, to);
        BigDecimal charged = rows.stream().map(SettlementRow::charged).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal paid = rows.stream().map(SettlementRow::paid).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal outstanding = rows.stream().map(SettlementRow::balance).filter(b -> b.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new SettlementView(kind, p.start(), p.end(), OfficeSupport.money(charged), OfficeSupport.money(paid), OfficeSupport.money(outstanding), rows);
    }

    // ---- reading the ledger

    private void requireVisible(OfficeSupport.Caller c, UUID employeeId) {
        if (c.admin() || c.finance()) {
            if (s.company.findEmployee(c.tenant(), employeeId).isEmpty()) throw new NotFoundException("Employee not found");
            return;
        }
        Integer n = db.queryForObject("select count(*) from company.employees e where e.tenant_id=? and e.id=? and (exists (select 1 from office.orders o where o.tenant_id=e.tenant_id and o.employee_id=e.id and "
                + OfficeSupport.providerSees("o") + ") or exists (select 1 from office.requests o where o.tenant_id=e.tenant_id and o.employee_id=e.id and " + OfficeSupport.providerSees("o") + "))",
                Integer.class, c.tenant(), employeeId, c.employeeId(), c.employeeId(), c.employeeId(), c.employeeId());
        if (n == null || n == 0) throw new NotFoundException("Employee not found");
    }

    private AccountView accountOf(UUID tenant, UUID employee) {
        var settings = s.settings(tenant);
        var p = OfficeRules.period(settings.period(), settings.weekStart(), LocalDate.now(zone));
        BigDecimal balance = s.balance(tenant, employee);
        BigDecimal purchases = db.queryForObject("select coalesce(sum(amount),0) from office.ledger_entries where tenant_id=? and employee_id=? and kind='CHARGE'", BigDecimal.class, tenant, employee);
        BigDecimal paid = db.queryForObject("select coalesce(-sum(amount),0) from office.ledger_entries where tenant_id=? and employee_id=? and kind='PAYMENT'", BigDecimal.class, tenant, employee);
        BigDecimal refunded = db.queryForObject("select coalesce(-sum(amount),0) from office.ledger_entries where tenant_id=? and employee_id=? and kind='REFUND'", BigDecimal.class, tenant, employee);
        BigDecimal limit = s.creditLimit(tenant, employee, settings);
        BigDecimal exposure = s.exposure(tenant, employee);
        String name = s.company.findEmployee(tenant, employee).map(e -> e.fullName()).orElse("");
        return new AccountView(employee, name, OfficeSupport.money(balance), OfficeSupport.money(purchases), OfficeSupport.money(paid), OfficeSupport.money(refunded), OfficeSupport.money(balance.max(BigDecimal.ZERO)),
                overdue(tenant, employee, p.start()), limit == null ? null : OfficeSupport.money(limit), limit == null ? null : OfficeSupport.money(limit.subtract(exposure).max(BigDecimal.ZERO)),
                OfficeSupport.money(exposure), p.start(), p.end(), settings.period());
    }

    /** What is still owed on charges made before the current settlement period began. */
    private BigDecimal overdue(UUID tenant, UUID employee, LocalDate periodStart) {
        OffsetDateTime before = periodStart.atStartOfDay(zone).toOffsetDateTime();
        BigDecimal v = db.queryForObject("select coalesce(sum(remaining),0) from (select e.amount - coalesce((select sum(a.amount) from office.payment_allocations a where a.charge_entry_id=e.id),0) "
                + "+ coalesce((select sum(r.amount) from office.ledger_entries r where r.reverses_entry_id=e.id and r.kind='REFUND'),0) as remaining from office.ledger_entries e "
                + "where e.tenant_id=? and e.employee_id=? and e.kind='CHARGE' and e.created_at < ?) x where remaining > 0", BigDecimal.class, tenant, employee, before);
        return OfficeSupport.money(v);
    }

    private List<EntryView> entries(UUID tenant, UUID employee, OffsetDateTime from, OffsetDateTime to, int limit) {
        return db.query("select id,kind,amount,ref_type,ref_id,memo,created_at from office.ledger_entries where tenant_id=? and employee_id=? and (?::timestamptz is null or created_at>=?) and (?::timestamptz is null or created_at<?) "
                        + "order by created_at desc, id limit ?",
                (rs, n) -> new EntryView((UUID) rs.getObject(1), rs.getString(2), OfficeSupport.money(rs.getBigDecimal(3)), rs.getString(4), (UUID) rs.getObject(5), rs.getString(6), rs.getObject(7, OffsetDateTime.class)),
                tenant, employee, from, from, to, to, limit);
    }

    private StatementView statementOf(UUID tenant, UUID employee, String period, LocalDate date) {
        var settings = s.settings(tenant);
        String kind = period == null || period.isBlank() ? settings.period() : period.toUpperCase();
        if (!List.of("WEEKLY", "MONTHLY").contains(kind)) throw new DomainException("PERIOD_INVALID");
        var p = OfficeRules.period(kind, settings.weekStart(), date == null ? LocalDate.now(zone) : date);
        OffsetDateTime from = p.start().atStartOfDay(zone).toOffsetDateTime(), to = p.end().plusDays(1).atStartOfDay(zone).toOffsetDateTime();
        BigDecimal opening = db.queryForObject("select coalesce(sum(amount),0) from office.ledger_entries where tenant_id=? and employee_id=? and created_at < ?", BigDecimal.class, tenant, employee, from);
        List<EntryView> inPeriod = entries(tenant, employee, from, to, 1000);
        BigDecimal charges = inPeriod.stream().filter(e -> e.kind().equals("CHARGE")).map(EntryView::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal payments = inPeriod.stream().filter(e -> e.kind().equals("PAYMENT")).map(e -> e.amount().negate()).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal refunds = inPeriod.stream().filter(e -> e.kind().equals("REFUND")).map(e -> e.amount().negate()).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal closing = opening.add(inPeriod.stream().map(EntryView::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        BigDecimal stillOwed = db.queryForObject("select coalesce(sum(remaining),0) from (select e.amount - coalesce((select sum(a.amount) from office.payment_allocations a where a.charge_entry_id=e.id),0) "
                + "+ coalesce((select sum(r.amount) from office.ledger_entries r where r.reverses_entry_id=e.id and r.kind='REFUND'),0) as remaining from office.ledger_entries e "
                + "where e.tenant_id=? and e.employee_id=? and e.kind='CHARGE' and e.created_at >= ? and e.created_at < ?) x where remaining > 0", BigDecimal.class, tenant, employee, from, to);
        return new StatementView(kind, p.start(), p.end(), OfficeSupport.money(opening), OfficeSupport.money(charges), OfficeSupport.money(payments), OfficeSupport.money(refunds), OfficeSupport.money(closing),
                OfficeSupport.money(stillOwed), inPeriod.stream().sorted(java.util.Comparator.comparing(EntryView::at)).toList());
    }
}
