package com.app.payment;

import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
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
import org.springframework.web.server.ResponseStatusException;

/**
 * Settles delivered orders with a vendor for a period. Amounts are computed here from the stored orders, never sent by a client.
 * Workflow: preview -> create (DRAFT, locks the orders) -> approve -> pay (records the bank/cash reference); a DRAFT or APPROVED
 * settlement can be voided, which frees its orders. Posting the payout to the ledger's vendor account is a separate step that
 * needs the finance team's chart of accounts.
 */
@RestController
@RequestMapping("/api/v1/settlements/vendors")
@PreAuthorize("hasAnyRole('COMPANY_ADMIN','FINANCE_ADMIN')")
class VendorSettlementController {

    /**
     * One period of one supplier. {@code kind} says what is being settled: the food a restaurant sold, the office stock a
     * supplier delivered, the jobs a workshop finished and was paid for. They are never mixed: a meal and a repair are
     * not the same money, and a supplier sells one kind of thing, not all of them.
     */
    record PeriodRequest(@NotNull UUID vendorId, @NotNull LocalDate from, @NotNull LocalDate to,
                         @NotNull @DecimalMin("0") @DecimalMax("0.5") BigDecimal commissionRate, String kind) {
        SettlementKind settledKind() { return SettlementKind.parse(kind); }
    }
    record PayRequest(@NotBlank @Size(max = 180) String payoutReference) {}
    record VoidRequest(@NotBlank @Size(max = 500) String reason) {}
    /** position says which way the money goes: VENDOR_OWED means the restaurant is owed net, VENDOR_OWES means it carries a credit. */
    record Preview(UUID vendorId, String vendorName, LocalDate from, LocalDate to, BigDecimal gross, BigDecimal commissionRate,
                   BigDecimal commission, BigDecimal cashCollected, BigDecimal net, String position, int orderCount) {}
    record SettlementView(UUID id, UUID vendorId, String vendorName, LocalDate periodStart, LocalDate periodEnd, BigDecimal gross,
                          BigDecimal commissionRate, BigDecimal commission, BigDecimal net, int orderCount, String status,
                          String payoutReference, OffsetDateTime createdAt, OffsetDateTime paidAt, String kind) {}

    record Source(String type, UUID id, BigDecimal amount) {}

    private static final String CANDIDATES = """
            select 'ORDER' t, o.id, (o.items_total + case when exists (select 1 from delivery_assignments d where d.tenant_id=o.tenant_id and d.order_id=o.id and d.status='DELIVERED') then 0 else o.delivery_fee end) amt from ordering.orders o
             where o.tenant_id=? and o.vendor_id=? and o.status='DELIVERED' and o.delivered_at >= ? and o.delivered_at < ?
               and not exists (select 1 from vendor_settlement_orders s where s.source_type='ORDER' and s.source_id=o.id)
            union all
            select 'GROUP' t, g.id, (coalesce((select sum(l.unit_price*l.quantity) from ordering.group_order_lines l where l.group_order_id=g.id),0) + case when exists (select 1 from delivery_assignments d where d.tenant_id=g.tenant_id and d.order_id=g.id and d.status='DELIVERED') then 0 else g.delivery_fee end) amt
              from ordering.group_orders g
             where g.tenant_id=? and g.vendor_id=? and g.status='DELIVERED' and g.confirmed_at >= ? and g.confirmed_at < ?
               and not exists (select 1 from vendor_settlement_orders s where s.source_type='GROUP' and s.source_id=g.id)
            """;

    /** What the company bought from a supplier of office stock in the period: tea, sugar, paper, one-off errands too. */
    private static final String SUPPLIES_CANDIDATES = """
            select 'SUPPLIES' t, p.id, p.amount amt from office.supplies_purchases p
             where p.tenant_id=? and p.vendor_id=? and p.purchased_on >= ? and p.purchased_on <= ?
               and not exists (select 1 from vendor_settlement_orders s where s.source_type='SUPPLIES' and s.source_id=p.id)
            """;

    /**
     * A workshop's paid jobs in the period, at the price that was approved for each of them plus the visit it charged.
     * The visit is the workshop's own money - it drove out and looked - so a settlement that left it out made the
     * inspection free for the company and paid for by the workshop.
     */
    private static final String MAINTENANCE_CANDIDATES = """
            select 'MAINTENANCE' t, r.id, r.quote_amount + coalesce(r.inspection_fee, 0) amt from maintenance.requests r
             where r.tenant_id=? and r.vendor_id=? and r.status='PAID' and r.paid_at >= ? and r.paid_at < ?
               and r.quote_amount is not null
               and not exists (select 1 from vendor_settlement_orders s where s.source_type='MAINTENANCE' and s.source_id=r.id)
            """;

    private final JdbcTemplate db;
    private final com.app.audit.AuditService audit;
    private final com.app.ledger.LedgerApi ledger;
    private final ZoneId zone;

    VendorSettlementController(JdbcTemplate db, com.app.audit.AuditService audit, com.app.ledger.LedgerApi ledger, @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.db = db;
        this.audit = audit;
        this.ledger = ledger;
        this.zone = ZoneId.of(zone);
    }

    @PostMapping("/preview")
    @Transactional(readOnly = true)
    Preview preview(@Valid @RequestBody PeriodRequest r) {
        UUID tenant = TenantContext.require();
        String vendorName = vendorName(tenant, r.vendorId());
        return toPreview(tenant, r, vendorName, candidates(tenant, r));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    SettlementView create(@Valid @RequestBody PeriodRequest r, @AuthenticationPrincipal Jwt jwt) {
        UUID tenant = TenantContext.require(), actor = UUID.fromString(jwt.getSubject());
        // A settlement is a bill for work that already happened: a period that ends tomorrow would book money the
        // company does not owe yet, and it shows on the administrator's screen as a future debt.
        // Today is the company's today, not the server's: a settlement created at 11 pm in Cairo is not billing tomorrow.
        java.time.LocalDate today = java.time.LocalDate.now(zone);
        if (r.to() != null && r.to().isAfter(today))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "SETTLEMENT_PERIOD_IN_FUTURE: the period ends " + r.to() + " and today is " + today);
        String vendorName = vendorName(tenant, r.vendorId());
        List<Source> sources = candidates(tenant, r);
        if (sources.isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SETTLEMENT_NOTHING_TO_SETTLE: no unsettled " + r.settledKind() + " for this supplier in the period");
        Preview p = toPreview(tenant, r, vendorName, sources);
        // Cash the supplier already took in the period can be more than the meals are worth: the settlement would then be
        // a negative bill, which the table refuses and which nobody can act on. Say what happened instead of failing on
        // a check constraint with "conflicting concurrent update".
        if (p.net().signum() < 0)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "SETTLEMENT_NET_NEGATIVE: the supplier already took " + p.cashCollected().toPlainString()
                            + " in cash in this period, more than the " + p.gross().toPlainString()
                            + " it sold; settle the difference with the supplier instead of raising a negative settlement");
        UUID id = UUID.randomUUID();
        db.update("insert into vendor_settlements(id,tenant_id,vendor_id,vendor_name,period_start,period_end,gross_amount,commission_rate,commission_amount,net_amount,order_count,status,created_by,kind) values (?,?,?,?,?,?,?,?,?,?,?,'DRAFT',?,?)",
                id, tenant, r.vendorId(), vendorName, r.from(), r.to(), p.gross(), r.commissionRate(), p.commission(), p.net(), sources.size(), actor, r.settledKind().name());
        try {
            for (Source s : sources) {
                db.update("insert into vendor_settlement_orders(settlement_id,source_type,source_id,amount) values (?,?,?,?)", id, s.type(), s.id(), s.amount());
            }
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // Not a race and not retryable: an order in this period is already inside another settlement. Saying
            // "conflicting concurrent update, retry" sent finance round the same loop for ever.
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "SETTLEMENT_ORDER_ALREADY_SETTLED: an order in this period is already in another settlement; void that one first");
        }
        audit.record(actor, "VENDOR_SETTLEMENT_CREATED", "vendor_settlement", id.toString(), "{\"net\":\"" + p.net().toPlainString() + "\",\"orders\":" + sources.size() + "}");
        return get(id, null);
    }

    /**
     * The restaurant's own statement. Same arithmetic as the admin preview, shown to the vendor itself: what it sold,
     * what the platform's commission is, what its own people already paid in cash at the counter, and the one number
     * that decides who pays whom - with the two ways that number can be settled.
     */
    record StatementLine(String key, String labelAr, BigDecimal amount) {}

    record VendorStatement(UUID vendorId, String vendorName, LocalDate from, LocalDate to, BigDecimal totalOrders,
                           BigDecimal commission, BigDecimal cashCollected, BigDecimal net, String position, int orderCount,
                           List<StatementLine> lines, String paymentNote, List<SettlementView> settlements) {}

    /**
     * The supplier's own statement. Only a supplier asks for it: an administrator or finance reading "mine" was handed
     * the first supplier in the company, which is neither theirs nor the one they meant.
     */
    @GetMapping("/mine")
    @PreAuthorize("hasRole('VENDOR_MANAGER')")
    @Transactional(readOnly = true)
    VendorStatement mine(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                         @RequestParam(defaultValue = "0.1") BigDecimal commissionRate,
                         @RequestParam(required = false) UUID vendorId,
                         @RequestParam(required = false) String kind,
                         org.springframework.security.core.Authentication auth) {
        UUID tenant = TenantContext.require();
        java.util.Set<UUID> mine = myVendors(tenant, auth);
        if (mine.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No restaurant is linked to this account");
        if (vendorId != null && !mine.contains(vendorId)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This restaurant is not yours");
        UUID vendor = vendorId != null ? vendorId : mine.iterator().next();
        // A statement is asked for by a person, not by a form: without dates it is this month, so a call never fails for
        // want of a parameter that has an obvious answer.
        LocalDate end = to != null ? to : LocalDate.now(zone);
        LocalDate start = from != null ? from : end.withDayOfMonth(1);
        if (start.isAfter(end)) throw new IllegalArgumentException("SETTLEMENT_PERIOD_INVALID: the start date is after the end date");
        PeriodRequest period = new PeriodRequest(vendor, start, end, commissionRate, kind);
        String name = vendorName(tenant, vendor);
        Preview p = toPreview(tenant, period, name, candidates(tenant, period));
        // The first line says what was counted, because a workshop's jobs are not a restaurant's orders and a box of tea
        // is neither. Cash at the counter only exists where an employee pays one, which is the restaurant's meals.
        String grossLabel = switch (period.settledKind()) {
            case ORDERS -> "إجمالي طلباتك في الفترة";
            case MAINTENANCE -> "إجمالي أعمال الصيانة في الفترة";
            case SUPPLIES -> "إجمالي مشتريات المكتب في الفترة";
            default -> "إجمالي المستحق في الفترة";
        };
        List<StatementLine> lines = new java.util.ArrayList<>();
        lines.add(new StatementLine("TOTAL_ORDERS", grossLabel, p.gross()));
        lines.add(new StatementLine("COMMISSION", "عمولة المنصة", p.commission()));
        if (period.settledKind() == SettlementKind.ORDERS)
            lines.add(new StatementLine("CASH_COLLECTED", "اللي قبضته كاش من الموظفين", p.cashCollected()));
        lines.add(new StatementLine("NET", p.net().signum() < 0 ? "عليك للمنصة" : "لك عند المنصة", p.net().abs()));
        String note = p.net().signum() < 0
                ? "المبلغ اللي عليك يتحوّل تحويل بنكي أو إنستاباي، أو يتخصم من التسوية الجاية."
                : "المبلغ اللي لك بيتحوّل في التسوية، أو بيتخصم من أي مبلغ عليك.";
        // Every settlement of his, newest first. The dates above narrow the preview, and they used to narrow this list
        // too - so a supplier who asked without dates was told he had no settlements at all, after being paid.
        List<SettlementView> settlements = db.query("""
                select * from vendor_settlements where tenant_id=? and vendor_id=? order by created_at desc limit 50
                """, this::map, tenant, vendor);
        return new VendorStatement(vendor, name, from, to, p.gross(), p.commission(), p.cashCollected(), p.net(),
                p.position(), p.orderCount(), lines, note, settlements);
    }

    /** A restaurant manager sees only their own restaurants; the company sees all of them. */
    private java.util.Set<UUID> myVendors(UUID tenant, org.springframework.security.core.Authentication auth) {
        boolean manager = auth.getAuthorities().stream().anyMatch(a -> "ROLE_VENDOR_MANAGER".equals(a.getAuthority()));
        boolean admin = auth.getAuthorities().stream().anyMatch(a -> "ROLE_COMPANY_ADMIN".equals(a.getAuthority()) || "ROLE_FINANCE_ADMIN".equals(a.getAuthority()));
        if (!manager || admin) return new java.util.HashSet<>(db.query("select id from vendor.vendors where tenant_id=?", (rs, n) -> rs.getObject(1, UUID.class), tenant));
        UUID employee = db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, UUID.fromString(auth.getName())).stream().findFirst().orElse(null);
        if (employee == null) return java.util.Set.of();
        return new java.util.HashSet<>(db.query("select vendor_id from vendor.vendor_managers where tenant_id=? and employee_id=?",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, employee));
    }

    /** Every settlement, newest first. A kind narrows it to one kind: meals, supplies, repairs, gifts or catering. */
    @GetMapping
    @Transactional(readOnly = true)
    List<SettlementView> list(@RequestParam(required = false) String kind) {
        UUID tenant = TenantContext.require();
        if (kind == null || kind.isBlank())
            return db.query("select * from vendor_settlements where tenant_id=? order by created_at desc limit 200", this::map, tenant);
        return db.query("select * from vendor_settlements where tenant_id=? and kind=? order by created_at desc limit 200", this::map, tenant,
                SettlementKind.parse(kind).name());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','FINANCE_ADMIN','VENDOR_MANAGER')")
    @Transactional(readOnly = true)
    SettlementView get(@PathVariable UUID id, org.springframework.security.core.Authentication auth) {
        UUID tenant = TenantContext.require();
        SettlementView s = db.query("select * from vendor_settlements where tenant_id=? and id=?", this::map, tenant, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Settlement not found"));
        // A supplier reads his own settlement and no other: the one that is not his is refused in words, not handed over.
        assertMine(tenant, s.vendorId(), auth);
        return s;
    }

    /** The supplier who owns the settlement reads it; the company reads every one. */
    private void assertMine(UUID tenant, UUID vendorId, org.springframework.security.core.Authentication auth) {
        boolean manager = auth != null && auth.getAuthorities().stream().anyMatch(a -> "ROLE_VENDOR_MANAGER".equals(a.getAuthority()));
        if (!manager) return;
        if (!myVendors(tenant, auth).contains(vendorId))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "NOT_YOUR_SETTLEMENT: التسوية دي مش لمطعمك");
    }

    @PostMapping("/{id}/approve")
    @Transactional
    SettlementView approve(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        UUID actor = UUID.fromString(jwt.getSubject());
        move(id, "DRAFT", "update vendor_settlements set status='APPROVED', approved_by=?, approved_at=now() where tenant_id=? and id=? and status='DRAFT'", actor);
        audit.record(actor, "VENDOR_SETTLEMENT_APPROVED", "vendor_settlement", id.toString(), null);
        return get(id, null);
    }

    @PostMapping("/{id}/pay")
    @Transactional
    SettlementView pay(@PathVariable UUID id, @Valid @RequestBody PayRequest r, @AuthenticationPrincipal Jwt jwt) {
        UUID actor = UUID.fromString(jwt.getSubject());
        UUID tenant = TenantContext.require();
        int n = db.update("update vendor_settlements set status='PAID', payout_reference=?, paid_by=?, paid_at=now() where tenant_id=? and id=? and status='APPROVED'",
                r.payoutReference().trim(), actor, tenant, id);
        if (n == 0) throw conflict(id, "APPROVED");
        postPayout(tenant, id, actor);
        audit.record(actor, "VENDOR_SETTLEMENT_PAID", "vendor_settlement", id.toString(), null);
        return get(id, null);
    }

    @PostMapping("/{id}/void")
    @Transactional
    SettlementView voidSettlement(@PathVariable UUID id, @Valid @RequestBody(required=false) VoidRequest r, @AuthenticationPrincipal Jwt jwt) {
        // Why a settlement was voided is the whole record of it: a call without that reason is refused in words.
        if (r == null || r.reason() == null || r.reason().isBlank())
            throw new com.app.shared.DomainException("VOID_REASON_REQUIRED: say why the settlement is voided, {\"reason\":\"...\"}");
        UUID actor = UUID.fromString(jwt.getSubject());
        UUID tenant = TenantContext.require();
        int n = db.update("update vendor_settlements set status='VOID', void_reason=?, voided_by=?, voided_at=now() where tenant_id=? and id=? and status in ('DRAFT','APPROVED')",
                r.reason().trim(), actor, tenant, id);
        if (n == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Only a draft or approved settlement can be voided");
        db.update("delete from vendor_settlement_orders where settlement_id=?", id);   // frees the orders for a new settlement
        audit.record(actor, "VENDOR_SETTLEMENT_VOIDED", "vendor_settlement", id.toString(), null);
        return get(id, null);
    }

    @GetMapping(value = "/{id}/statement.csv", produces = "text/csv")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','FINANCE_ADMIN','VENDOR_MANAGER')")
    @Transactional(readOnly = true)
    ResponseEntity<byte[]> statement(@PathVariable UUID id, org.springframework.security.core.Authentication auth) {
        SettlementView s = get(id, auth);
        StringBuilder csv = new StringBuilder("vendor,period_start,period_end,source,id,amount\n");
        db.query("select source_type, source_id, amount from vendor_settlement_orders where settlement_id=? order by source_type, source_id", rs -> {
            csv.append(esc(s.vendorName())).append(',').append(s.periodStart()).append(',').append(s.periodEnd()).append(',')
                    .append(rs.getString(1)).append(',').append(rs.getString(2)).append(',').append(rs.getBigDecimal(3).toPlainString()).append('\n');
        }, id);
        csv.append("TOTAL gross,,,,,").append(s.gross().toPlainString()).append('\n')
                .append("commission (").append(s.commissionRate().toPlainString()).append("),,,,,").append(s.commission().toPlainString()).append('\n')
                .append("NET payable,,,,,").append(s.net().toPlainString()).append('\n');
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=settlement-" + id + ".csv").body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Books the payout in the ledger: for every settled order, the vendor payable goes down by the order's amount minus the commission,
     * paid out of PAYMENT_CLEARING (a bank or provider transfer). The last order absorbs rounding so the postings add up to the settlement's net.
     * The commission stays in VENDOR_PAYABLE until finance books it as income. Keys make a retry safe; any failure rolls the whole payment back.
     */
    private void postPayout(UUID tenant, UUID settlementId, UUID actor) {
        BigDecimal rate = db.queryForObject("select commission_rate from vendor_settlements where tenant_id=? and id=?", BigDecimal.class, tenant, settlementId);
        BigDecimal net = db.queryForObject("select net_amount from vendor_settlements where tenant_id=? and id=?", BigDecimal.class, tenant, settlementId);
        List<Source> parts = db.query("select source_type, source_id, amount from vendor_settlement_orders where settlement_id=? order by source_type, source_id",
                (rs, n) -> new Source(rs.getString(1), (UUID) rs.getObject(2), rs.getBigDecimal(3)), settlementId);
        BigDecimal paid = BigDecimal.ZERO;
        for (int i = 0; i < parts.size(); i++) {
            Source s = parts.get(i);
            BigDecimal share = i == parts.size() - 1 ? net.subtract(paid) : s.amount().multiply(BigDecimal.ONE.subtract(rate)).setScale(2, RoundingMode.HALF_EVEN);
            paid = paid.add(share);
            if (share.signum() > 0) {
                ledger.postVendorSettlement(tenant, s.id(), com.app.shared.Money.of(share, com.app.shared.Money.EGP), com.app.ledger.LedgerAccount.PAYMENT_CLEARING,
                        null, actor, "vendor-settlement:" + settlementId + ":" + s.id());
            }
        }
    }

    private void move(UUID id, String expected, String sql, UUID actor) {
        int n = db.update(sql, actor, TenantContext.require(), id);
        if (n == 0) throw conflict(id, expected);
    }

    private static ResponseStatusException conflict(UUID id, String expected) {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Settlement " + id + " is not " + expected);
    }

    /**
     * What this kind of settlement collects from the period. Each kind reads its own sources, so a settlement of one kind
     * can never pick up the money of another, and a source that is already inside a settlement is never collected twice.
     */
    List<Source> candidates(UUID tenant, PeriodRequest r) {
        if (r.to().isBefore(r.from())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The period end is before its start");
        Timestamp from = Timestamp.from(r.from().atStartOfDay(zone).toInstant());
        Timestamp to = Timestamp.from(r.to().plusDays(1).atStartOfDay(zone).toInstant());
        org.springframework.jdbc.core.RowMapper<Source> row = (rs, n) -> new Source(rs.getString(1), (UUID) rs.getObject(2), rs.getBigDecimal(3));
        return switch (r.settledKind()) {
            // The meals the restaurant delivered in the period, and the shared orders it hosted.
            case ORDERS -> db.query(CANDIDATES, row, tenant, r.vendorId(), from, to, tenant, r.vendorId(), from, to);
            // The jobs this workshop finished and finance paid for in the period, at the price that was approved.
            case MAINTENANCE -> db.query(MAINTENANCE_CANDIDATES, row, tenant, r.vendorId(), from, to);
            // What the company bought from a supplier of office stock in the period, month by month or one errand at a
            // time. A purchase the office boy paid for himself outside the app is not here, because it is not recorded.
            case SUPPLIES -> db.query(SUPPLIES_CANDIDATES, row, tenant, r.vendorId(), r.from(), r.to());
            // A gift campaign and a catered event are billed by the flow that owns them, at the total that was approved.
            case GIFTS, CATERING -> throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "SETTLEMENT_KIND_AUTOMATIC: a gift campaign and a catered event are billed from their own screens, not collected here");
        };
    }

    Preview toPreview(UUID tenant, PeriodRequest r, String vendorName, List<Source> sources) {
        BigDecimal gross = sources.stream().map(Source::amount).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_EVEN);
        BigDecimal commission = gross.multiply(r.commissionRate()).setScale(2, RoundingMode.HALF_EVEN);
        // Cash the restaurant already took at the counter is not money the company owes it; it is subtracted here and
        // a negative net carries over to the next settlement instead of being paid twice.
        // A workshop takes no cash at a counter, so there is nothing to subtract there.
        BigDecimal cash = r.settledKind() != SettlementKind.ORDERS ? BigDecimal.ZERO : db.query("""
                select coalesce(sum(o.items_total + o.delivery_fee - o.company_subsidy),0) from ordering.orders o
                 where o.tenant_id=? and o.vendor_id=? and o.status='DELIVERED' and o.payment_mode='CASH'
                   and o.delivered_at >= ? and o.delivered_at < ?
                """, (rs, n) -> rs.getBigDecimal(1),
                tenant, r.vendorId(),
                Timestamp.from(r.from().atStartOfDay(zone).toInstant()),
                Timestamp.from(r.to().plusDays(1).atStartOfDay(zone).toInstant())).stream().findFirst().orElse(BigDecimal.ZERO);
        BigDecimal cashCollected = (cash == null ? BigDecimal.ZERO : cash).setScale(2, RoundingMode.HALF_EVEN);
        BigDecimal net = gross.subtract(commission).subtract(cashCollected);
        return new Preview(r.vendorId(), vendorName, r.from(), r.to(), gross, r.commissionRate(), commission,
                cashCollected, net, net.signum() < 0 ? "VENDOR_OWES" : "VENDOR_OWED", sources.size());
    }

    String vendorName(UUID tenant, UUID vendorId) {
        return db.query("select name from vendor.vendors where tenant_id=? and id=?", (rs, n) -> rs.getString(1), tenant, vendorId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Vendor not found"));
    }

    private SettlementView map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new SettlementView((UUID) rs.getObject("id"), (UUID) rs.getObject("vendor_id"), rs.getString("vendor_name"),
                rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class), rs.getBigDecimal("gross_amount"),
                rs.getBigDecimal("commission_rate"), rs.getBigDecimal("commission_amount"), rs.getBigDecimal("net_amount"), rs.getInt("order_count"),
                rs.getString("status"), rs.getString("payout_reference"), rs.getObject("created_at", OffsetDateTime.class), rs.getObject("paid_at", OffsetDateTime.class),
                rs.getString("kind"));
    }

    private static String esc(String v) { return '"' + v.replace("\"", "\"\"") + '"'; }
}
