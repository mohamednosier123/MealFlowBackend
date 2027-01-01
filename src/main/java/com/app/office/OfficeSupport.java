package com.app.office;

import com.app.audit.AuditService;
import com.app.company.CompanyApi;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import com.app.shared.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** What every Office Services endpoint needs: who is calling, the company's settings, stock, the tab ledger, notifications and audit. */
@Component
class OfficeSupport {

    record Caller(UUID tenant, UUID userId, UUID employeeId, Set<String> roles) {
        boolean admin() { return roles.contains("COMPANY_ADMIN") || roles.contains("SUPER_ADMIN"); }
        boolean finance() { return admin() || roles.contains("FINANCE_ADMIN"); }
        boolean provider() { return roles.contains("OFFICE_PROVIDER"); }
        boolean coordinator() { return roles.contains("SERVICE_COORDINATOR"); }
        OfficeRules.Actor actorForStaff() { return admin() ? OfficeRules.Actor.ADMIN : OfficeRules.Actor.PROVIDER; }
    }

    record Settings(boolean enabled, boolean payLater, boolean payImmediately, String period, DayOfWeek weekStart, BigDecimal defaultCreditLimit, int expectedPrepMinutes,
                    boolean allowCashToProvider, boolean allowCreditWeek, boolean allowCreditMonth,
                    BigDecimal platformRateCompany, BigDecimal platformRateProvider) {}

    final JdbcTemplate db;
    final CompanyApi company;
    final AuditService audit;
    private final ApplicationEventPublisher events;

    OfficeSupport(JdbcTemplate db, CompanyApi company, AuditService audit, ApplicationEventPublisher events) {
        this.db = db;
        this.company = company;
        this.audit = audit;
        this.events = events;
    }

    // ---- who is calling

    Caller caller(Jwt jwt, Authentication auth) {
        UUID tenant = TenantContext.require(), user = UUID.fromString(jwt.getSubject());
        UUID employee = company.findEmployeeByUser(tenant, user).map(e -> e.id())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "No employee profile for this account"));
        Set<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority().replaceFirst("^ROLE_", "")).collect(Collectors.toSet());
        return new Caller(tenant, user, employee, roles);
    }

    Caller staff(Jwt jwt, Authentication auth) {
        Caller c = caller(jwt, auth);
        if (!c.admin() && !c.provider()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Office staff only");
        return c;
    }

    /**
     * Reading the office's queue is part of coordinating orders: the coordinator sees the same lists as the office
     * without gaining any of the buttons that move an order.
     */
    Caller staffRead(Jwt jwt, Authentication auth) {
        UUID tenant = TenantContext.require(), user = UUID.fromString(jwt.getSubject());
        Set<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority().replaceFirst("^ROLE_", "")).collect(Collectors.toSet());
        boolean readsTheQueue = roles.contains("COMPANY_ADMIN") || roles.contains("SUPER_ADMIN")
                || roles.contains("OFFICE_PROVIDER") || roles.contains("SERVICE_COORDINATOR");
        // Nobody else reads it: a kitchen and an ordinary employee stay refused, as they were.
        if (!readsTheQueue) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Office staff only");
        UUID employee = company.findEmployeeByUser(tenant, user).map(e -> e.id()).orElse(null);
        // A coordinator or an administrator reads the company's queue and needs no pantry profile of his own to do it. An
        // office boy does: the queue is scoped to him and to the locations he serves, so without him there is nothing to
        // scope to.
        boolean readsWithoutProfile = roles.contains("COMPANY_ADMIN") || roles.contains("SUPER_ADMIN") || roles.contains("SERVICE_COORDINATOR");
        if (employee == null && !readsWithoutProfile) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No employee profile for this account");
        return new Caller(tenant, user, employee, roles);
    }

    Caller admin(Jwt jwt, Authentication auth) {
        Caller c = caller(jwt, auth);
        if (!c.admin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Company administrators only");
        return c;
    }

    // ---- settings

    Settings settings(UUID tenant) {
        return db.query("select enabled,pay_later_enabled,pay_immediately_enabled,settlement_period,week_start,default_credit_limit,expected_prep_minutes,allow_cash_to_provider,allow_credit_week,allow_credit_month,platform_rate_company,platform_rate_provider from office.settings where tenant_id=?",
                (rs, n) -> new Settings(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3), rs.getString(4), DayOfWeek.valueOf(rs.getString(5)), rs.getBigDecimal(6), rs.getInt(7),
                        rs.getBoolean(8), rs.getBoolean(9), rs.getBoolean(10), rs.getBigDecimal(11), rs.getBigDecimal(12)), tenant)
                .stream().findFirst().orElse(new Settings(false, true, true, "WEEKLY", DayOfWeek.SATURDAY, null, 60, true, true, false, BigDecimal.ZERO, BigDecimal.ZERO));
    }

    Settings requireEnabled(UUID tenant) {
        Settings s = settings(tenant);
        if (!s.enabled()) throw new ConflictException("OFFICE_SERVICES_DISABLED: Office Services are not enabled for this company");
        return s;
    }

    /**
     * The office boy's three choices in the words the product uses: cash now, cash in a week, or the company pays and
     * charges the salary. The older names still work, because a client in someone's hands may still send them.
     */
    String requirePaymentMethod(Settings s, String method) {
        String m = method == null ? "" : method.toUpperCase(Locale.ROOT);
        // One meaning, one name: the old names are still accepted at the door and stored as the new one, because a
        // client in someone's hands may still send them.
        if (m.equals("IMMEDIATE") || m.equals("DEFERRED") && !s.payLater()) m = "CASH";
        if (m.equals("CASH_IN_A_WEEK") || m.equals("CREDIT")) m = "CREDIT_WEEK";
        if (m.equals("DEFERRED")) m = "TAB";
        if (m.equals("TAB") && s.payLater()) return "TAB";
        if (m.equals("CASH") && s.allowCashToProvider()) return "CASH";
        if (m.equals("CREDIT_WEEK") && s.allowCreditWeek()) return "CREDIT_WEEK";
        throw new DomainException("PAYMENT_METHOD_NOT_ALLOWED: " + method);
    }

    /** True when the caller asked for the week, whatever name it used. */
    static boolean wantsWeek(String method) {
        if (method == null) return false;
        String m = method.trim().toUpperCase(Locale.ROOT);
        return m.equals("CASH_IN_A_WEEK") || m.equals("CREDIT") || m.equals("CREDIT_WEEK");
    }

    /**
     * The office boy buying from an outside vendor: he pays the vendor cash now, or the company pays the vendor later.
     * A week in between is a different arrangement and belongs to the employee paying him, not to the vendor.
     */
    static String requirePurchaseMethod(String method) {
        String m = method == null || method.isBlank() ? "CASH" : method.trim().toUpperCase(Locale.ROOT);
        if (m.equals("DEFERRED") || m.equals("TAB")) return "DEFERRED";
        if (m.equals("CASH") || m.equals("IMMEDIATE")) return "CASH";
        throw new DomainException("PURCHASE_PAYMENT_METHOD_NOT_ALLOWED: " + method + " (use CASH or DEFERRED)");
    }

    /**
     * One person, one door: a week that is already late - with the office boy or at the buffet - stops a new one, so
     * nobody escapes by carrying two. An administrator can lift it for a person, and the reason stays on record.
     */
    int lateWeekCash(UUID tenant, UUID employeeId) {
        Integer office = db.queryForObject("""
                select count(*) from office.provider_credit
                 where tenant_id=? and employee_id=? and status='DUE' and due_date < current_date and week_block_waived_at is null
                """, Integer.class, tenant, employeeId);
        Integer buffet = db.queryForObject("""
                select count(*) from buffet_reservations
                 where tenant_id=? and employee_id=? and payment_mode in ('CREDIT_WEEK','CASH_IN_A_WEEK') and cash_collected_at is null
                   and week_block_waived_at is null and status in ('CONFIRMED','DELIVERED')
                   and cash_due_at is not null and cash_due_at < now()
                """, Integer.class, tenant, employeeId);
        return (office == null ? 0 : office) + (buffet == null ? 0 : buffet);
    }

    /** Lifting the week's block for one person, on both sides of the same debt, with who and why written down. */
    void waiveWeekBlock(UUID tenant, UUID employeeId, UUID actor, String reason) {
        db.update("""
                update office.provider_credit set week_block_waived_at=now(), week_block_waived_by=?, week_block_waiver_reason=?
                 where tenant_id=? and employee_id=? and status='DUE' and due_date < current_date and week_block_waived_at is null
                """, actor, reason, tenant, employeeId);
        db.update("""
                update buffet_reservations set week_block_waived_at=now(), week_block_waived_by=?, week_block_waiver_reason=?
                 where tenant_id=? and employee_id=? and payment_mode in ('CREDIT_WEEK','CASH_IN_A_WEEK') and cash_collected_at is null
                   and week_block_waived_at is null
                """, actor, reason, tenant, employeeId);
    }

    void requireLocation(UUID tenant, UUID locationId) {
        Integer n = db.queryForObject("select count(*) from office.locations where tenant_id=? and id=? and active", Integer.class, tenant, locationId);
        if (n == null || n == 0) throw new DomainException("LOCATION_INVALID: choose a delivery location");
    }

    // ---- who may see what (provider scope: no scope rows = the whole company, otherwise the chosen locations and everything below them)

    /** SQL condition for rows of table alias [a] having location_id; takes the provider's employee id twice. */
    static final String PROVIDER_SEES = "(not exists (select 1 from office.provider_scopes s where s.tenant_id=%1$s.tenant_id and s.employee_id=?) "
            + "or exists (select 1 from office.provider_scopes s where s.tenant_id=%1$s.tenant_id and s.employee_id=? and s.location_id in "
            + "(with recursive up as (select id,parent_id from office.locations where id=%1$s.location_id union all select l.id,l.parent_id from office.locations l join up on l.id=up.parent_id) select id from up)))";

    static String providerSees(String alias) { return String.format(PROVIDER_SEES, alias); }

    List<UUID> providersFor(UUID tenant, UUID locationId) {
        return db.query("select p.employee_id from office.providers p where p.tenant_id=? and p.active and (not exists (select 1 from office.provider_scopes s where s.employee_id=p.employee_id) "
                        + "or exists (select 1 from office.provider_scopes s where s.employee_id=p.employee_id and s.location_id in "
                        + "(with recursive up as (select id,parent_id from office.locations where id=? union all select l.id,l.parent_id from office.locations l join up on l.id=up.parent_id) select id from up)))",
                (rs, n) -> (UUID) rs.getObject(1), tenant, locationId);
    }

    // ---- notifications

    /**
     * A message in both languages. A notification without a body arrives as a headline with nothing under it, so a call
     * site that has nothing more to add still gets a line saying what it is about and where.
     */
    void notify(UUID tenant, Collection<UUID> recipients, String titleEn, String titleAr, String bodyEn, String bodyAr, String targetType, UUID target) {
        if (recipients == null || recipients.isEmpty()) return;
        String en = bodyEn == null || bodyEn.isBlank() ? titleEn + " · " + place(targetType, false) : bodyEn;
        String ar = bodyAr == null || bodyAr.isBlank() ? titleAr + " · " + place(targetType, true) : bodyAr;
        events.publishEvent(new OfficeNotification(tenant, recipients, Map.of("t_en", titleEn, "t_ar", titleAr, "b_en", en, "b_ar", ar), targetType, String.valueOf(target),
                "OFFICE_UPDATE", com.app.shared.ActingUser.id()));
    }

    /**
     * An order changing state is an order status, not an office memo: it goes out as ORDER_STATUS with the order's own
     * status, so the same fact reads the same way whether the order came from the restaurant or from the office boy.
     */
    void notifyStatus(UUID tenant, Collection<UUID> recipients, String status, String summary, String where, String targetType, UUID target) {
        if (recipients == null || recipients.isEmpty()) return;
        Map<String, String> params = new java.util.HashMap<>();
        // The office's own word for "ready" is READY_FOR_DELIVERY; the shared wording knows it as READY, and one fact
        // should not read two ways because two modules named it differently.
        params.put("status", "READY_FOR_DELIVERY".equals(status) ? "READY" : status);
        params.put("title", summary == null ? "" : summary);
        params.put("vendor", where == null ? "" : where);
        events.publishEvent(new OfficeNotification(tenant, recipients, params, targetType, String.valueOf(target), "ORDER_STATUS", com.app.shared.ActingUser.id()));
    }

    /** What is in an order, short enough to read on a phone. */
    String orderSummary(UUID tenant, UUID orderId) {
        String items = db.query("select string_agg(name || ' ×' || quantity, '، ' order by name) from office.order_items where tenant_id=? and order_id=?",
                (rs, n) -> rs.getString(1), tenant, orderId).stream().filter(java.util.Objects::nonNull).findFirst().orElse("");
        return items.isBlank() ? "طلب مكتبي" : items;
    }

    /** What was asked for, short enough to read on a phone. */
    String requestSummary(UUID tenant, UUID requestId) {
        return db.query("select name || case when quantity > 1 then ' ×' || quantity else '' end from office.requests where tenant_id=? and id=?",
                (rs, n) -> rs.getString(1), tenant, requestId).stream().filter(java.util.Objects::nonNull).findFirst().orElse("");
    }

    /** Where the thing is going, by the name the person gave the place. */
    String locationName(UUID tenant, UUID locationId) {
        if (locationId == null) return "";
        return db.query("select name from office.locations where tenant_id=? and id=?", (rs, n) -> rs.getString(1), tenant, locationId)
                .stream().filter(java.util.Objects::nonNull).findFirst().orElse("");
    }

    private static String place(String targetType, boolean arabic) {
        String t = targetType == null ? "" : targetType;
        return switch (t) {
            case "OFFICE_ORDER" -> arabic ? "طلب من المكتب" : "an office order";
            case "OFFICE_REQUEST" -> arabic ? "طلب منتج" : "a product request";
            case "OFFICE_ACCOUNT" -> arabic ? "حساب المكتب" : "the office account";
            case "OFFICE_SUBSCRIPTION" -> arabic ? "اشتراك المكتب" : "an office subscription";
            case "OFFICE_PRODUCT" -> arabic ? "مخزون المكتب" : "office stock";
            default -> arabic ? "المكتب" : "the office";
        };
    }

    // ---- stock

    /** Takes stock out for a sale. The update itself is the guard, so two buyers can never both get the last unit. */
    void deductStock(UUID tenant, UUID productId, int qty, String refType, UUID refId, UUID by, UUID locationForAlert) {
        var row = db.query("select name,track_stock,made_to_order,min_stock from office.products where tenant_id=? and id=?",
                (rs, n) -> new Object[]{rs.getString(1), rs.getBoolean(2), rs.getBoolean(3), rs.getInt(4)}, tenant, productId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Product not found"));
        if (!(Boolean) row[1] || (Boolean) row[2]) return;                        // not tracked, or made to order
        Integer left = db.query("update office.products set stock_qty = stock_qty - ?, updated_at = now() where tenant_id=? and id=? and stock_qty >= ? returning stock_qty",
                (rs, n) -> rs.getInt(1), qty, tenant, productId, qty).stream().findFirst().orElse(null);
        if (left == null) throw new ConflictException("OUT_OF_STOCK: " + row[0]);
        db.update("insert into office.inventory_transactions(id,tenant_id,product_id,delta,balance_after,reason,ref_type,ref_id,by_user) values (?,?,?,?,?,'SALE',?,?,?)",
                UUID.randomUUID(), tenant, productId, -qty, left, refType, refId, by);
        int min = (Integer) row[3];
        if (left <= min && left + qty > min) {
            notify(tenant, providersFor(tenant, locationForAlert), "Low stock", "المخزون قرب يخلص", row[0] + " - " + left + " left", row[0] + " - المتاح " + left, "OFFICE_PRODUCT", productId);
        }
    }

    void restoreStock(UUID tenant, UUID productId, int qty, String reason, String refType, UUID refId, UUID by) {
        Integer left = db.query("update office.products set stock_qty = stock_qty + ?, updated_at = now() where tenant_id=? and id=? and track_stock and not made_to_order returning stock_qty",
                (rs, n) -> rs.getInt(1), qty, tenant, productId).stream().findFirst().orElse(null);
        if (left == null) return;
        db.update("insert into office.inventory_transactions(id,tenant_id,product_id,delta,balance_after,reason,ref_type,ref_id,by_user) values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), tenant, productId, qty, left, reason, refType, refId, by);
    }

    // ---- what the platform earns

    /** Records the platform's cut on one side of a sale. The rate comes from the settings, never from a constant. */
    void recordPlatformFee(UUID tenant, String side, String refType, UUID refId, BigDecimal base, BigDecimal rate) {
        if (rate == null || rate.signum() <= 0 || base == null || base.signum() <= 0) return;
        BigDecimal fee = base.multiply(rate).setScale(2, RoundingMode.HALF_EVEN);
        db.update("insert into office.platform_fees(id,tenant_id,side,ref_type,ref_id,base_amount,rate,fee_amount) values (?,?,?,?,?,?,?,?) on conflict (tenant_id,side,ref_type,ref_id) do nothing",
                UUID.randomUUID(), tenant, side, refType, refId, base, rate, fee);
    }

    // ---- credit with the office boy

    /** End of the current week (the day before the company's week starts), or the end of the current month. */
    LocalDate dueDate(Settings s, String term) {
        LocalDate today = LocalDate.now();
        if ("MONTH".equalsIgnoreCase(term)) return today.with(java.time.temporal.TemporalAdjusters.lastDayOfMonth());
        java.time.DayOfWeek start = s.weekStart();
        LocalDate next = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(start));
        LocalDate weekEnd = next.minusDays(1);    // the last day before the week starts again
        // "Cash in a week" is a week from now, never sooner: bought on the last day of the week it would otherwise be
        // due the same afternoon, which is cash now with extra steps.
        LocalDate aWeek = today.plusDays(7);
        return weekEnd.isAfter(aWeek) ? weekEnd : aWeek;
    }

    /** What the employee owes the office boy for this order: paid already when it was cash, due on a date when it was credit. */
    UUID providerCredit(UUID tenant, UUID employee, UUID provider, UUID orderId, BigDecimal amount, String method, LocalDate due, UUID by) {
        UUID id = UUID.randomUUID();
        boolean cash = "CASH".equals(method);
        // Cash handed over at the door is still owed until the office boy says he has it: a debt that marks itself paid is
        // a debt nobody ever confirms, and the person's screen then says nothing is outstanding while his pocket disagrees.
        List<UUID> inserted = db.query("insert into office.provider_credit(id,tenant_id,employee_id,provider_employee_id,order_id,amount,due_date,status,paid_at,recorded_by) "
                        + "values (?,?,?,?,?,?,?,'DUE',null,null) on conflict (tenant_id,order_id) do nothing returning id",
                (rs, n) -> (UUID) rs.getObject(1), id, tenant, employee, provider, orderId, amount, due);
        if (inserted.isEmpty()) return db.queryForObject("select id from office.provider_credit where tenant_id=? and order_id=?", UUID.class, tenant, orderId);
        db.update("update office.orders set provider_credit_id=?,due_date=? where tenant_id=? and id=?", id, due, tenant, orderId);
        return id;
    }

    /**
     * The same debt for something that was not in the catalogue: a request the office boy bought. One account, one set of
     * states, so the employee reads a single number whether the thing came from the list or not.
     */
    UUID providerCreditForRequest(UUID tenant, UUID employee, UUID provider, UUID requestId, BigDecimal amount, String method, LocalDate due, UUID by) {
        UUID id = UUID.randomUUID();
        boolean cash = "CASH".equals(method);
        List<UUID> inserted = db.query("insert into office.provider_credit(id,tenant_id,employee_id,provider_employee_id,request_id,amount,due_date,status,paid_at,recorded_by,source) "
                        + "values (?,?,?,?,?,?,?,?,'DUE',null,null,'REQUEST') on conflict (tenant_id,request_id) do nothing returning id",
                (rs, n) -> (UUID) rs.getObject(1), id, tenant, employee, provider, requestId, amount, due, cash ? "PAID" : "DUE",
                cash ? java.time.OffsetDateTime.now() : null, cash ? by : null);
        if (inserted.isEmpty()) return db.queryForObject("select id from office.provider_credit where tenant_id=? and request_id=?", UUID.class, tenant, requestId);
        return id;
    }

    // ---- the tab ledger

    /** One lock per employee account, so charges, payments and refunds of one person are applied one at a time. */
    void lockAccount(UUID tenant, UUID employee) {
        db.update("insert into office.employee_accounts(tenant_id,employee_id) values (?,?) on conflict do nothing", tenant, employee);
        db.queryForObject("select employee_id from office.employee_accounts where tenant_id=? and employee_id=? for update", UUID.class, tenant, employee);
    }

    BigDecimal balance(UUID tenant, UUID employee) {
        return db.queryForObject("select coalesce(sum(amount),0) from office.ledger_entries where tenant_id=? and employee_id=?", BigDecimal.class, tenant, employee);
    }

    BigDecimal creditLimit(UUID tenant, UUID employee, Settings s) {
        return db.query("select credit_limit from office.employee_accounts where tenant_id=? and employee_id=?", (rs, n) -> rs.getBigDecimal(1), tenant, employee)
                .stream().filter(java.util.Objects::nonNull).findFirst().orElse(s.defaultCreditLimit());
    }

    /** What the employee owes now plus what they have already committed to buy on the tab but has not received yet. */
    BigDecimal exposure(UUID tenant, UUID employee) {
        BigDecimal orders = db.queryForObject("select coalesce(sum(total),0) from office.orders where tenant_id=? and employee_id=? and payment_method='TAB' and status in ('PENDING','ACCEPTED','PREPARING','READY_FOR_DELIVERY','OUT_FOR_DELIVERY')",
                BigDecimal.class, tenant, employee);
        BigDecimal requests = db.queryForObject("select coalesce(sum(q.total),0) from office.requests r join office.quotations q on q.request_id=r.id and q.status='APPROVED' "
                + "where r.tenant_id=? and r.employee_id=? and r.payment_method='TAB' and r.status in ('APPROVED','PURCHASING','READY')", BigDecimal.class, tenant, employee);
        return balance(tenant, employee).add(orders).add(requests);
    }

    void enforceCreditLimit(UUID tenant, UUID employee, BigDecimal newAmount, Settings s) {
        BigDecimal limit = creditLimit(tenant, employee, s);
        if (limit == null) return;
        if (exposure(tenant, employee).add(newAmount).compareTo(limit) > 0) throw new ConflictException("CREDIT_LIMIT_EXCEEDED: the tab limit is " + limit.setScale(2, RoundingMode.HALF_EVEN).toPlainString());
    }

    /** Books what the employee owes. Safe to call again for the same key: the second call changes nothing and returns the first entry. */
    UUID postCharge(UUID tenant, UUID employee, BigDecimal amount, String refType, UUID refId, String key, UUID by, String memo) {
        UUID id = UUID.randomUUID();
        List<UUID> inserted = db.query("insert into office.ledger_entries(id,tenant_id,employee_id,kind,amount,ref_type,ref_id,idempotency_key,memo,created_by) values (?,?,?,'CHARGE',?,?,?,?,?,?) "
                + "on conflict (tenant_id,idempotency_key) do nothing returning id", (rs, n) -> (UUID) rs.getObject(1), id, tenant, employee, amount, refType, refId, key, memo, by);
        if (!inserted.isEmpty()) return id;
        return db.queryForObject("select id from office.ledger_entries where tenant_id=? and idempotency_key=?", UUID.class, tenant, key);
    }

    record Outstanding(UUID chargeId, BigDecimal remaining) {}

    /** Charges still owed, oldest first: the charge minus what payments were spread onto it minus refunds against it. */
    List<OfficeRules.Outstanding> outstandingCharges(UUID tenant, UUID employee) {
        return db.query("select e.id, e.amount - coalesce((select sum(a.amount) from office.payment_allocations a where a.charge_entry_id=e.id),0) "
                        + "+ coalesce((select sum(r.amount) from office.ledger_entries r where r.reverses_entry_id=e.id and r.kind='REFUND'),0) as remaining "
                        + "from office.ledger_entries e where e.tenant_id=? and e.employee_id=? and e.kind='CHARGE' order by e.created_at, e.id",
                (rs, n) -> new OfficeRules.Outstanding((UUID) rs.getObject(1), rs.getBigDecimal(2)), tenant, employee)
                .stream().filter(o -> o.remaining().signum() > 0).toList();
    }

    record PaymentResult(UUID paymentId, BigDecimal amount, boolean replay) {}

    /**
     * Records money received and spreads it over what is owed (oldest first, or onto one given charge). Safe to repeat with the same key.
     * Paying more than is owed is refused: the tab never goes into credit by accident.
     */
    PaymentResult recordPayment(UUID tenant, UUID employee, BigDecimal amount, String method, UUID by, String reference, String key, UUID onlyCharge) {
        if (amount == null || amount.signum() <= 0) throw new DomainException("PAYMENT_INVALID: the amount must be more than zero");
        lockAccount(tenant, employee);
        List<UUID> existing = db.query("select id from office.payments where tenant_id=? and idempotency_key=?", (rs, n) -> (UUID) rs.getObject(1), tenant, key);
        if (!existing.isEmpty()) return new PaymentResult(existing.get(0), amount, true);
        List<OfficeRules.Outstanding> owed = outstandingCharges(tenant, employee);
        if (onlyCharge != null) owed = owed.stream().filter(o -> o.chargeId().equals(onlyCharge)).toList();
        List<OfficeRules.Allocation> parts;
        try {
            parts = OfficeRules.allocate(amount, owed);
        } catch (IllegalArgumentException e) {
            throw new ConflictException("PAYMENT_EXCEEDS_OUTSTANDING: the employee owes less than this payment");
        }
        UUID id = UUID.randomUUID();
        db.update("insert into office.payments(id,tenant_id,employee_id,amount,method,collected_by,reference,idempotency_key) values (?,?,?,?,?,?,?,?)", id, tenant, employee, amount, method, by, reference, key);
        db.update("insert into office.ledger_entries(id,tenant_id,employee_id,kind,amount,ref_type,ref_id,idempotency_key,memo,created_by) values (?,?,?,'PAYMENT',?,'PAYMENT',?,?,?,?)",
                UUID.randomUUID(), tenant, employee, amount.negate(), id, "payment:" + id, reference, by);
        for (OfficeRules.Allocation a : parts) {
            db.update("insert into office.payment_allocations(id,tenant_id,payment_id,charge_entry_id,amount) values (?,?,?,?,?)", UUID.randomUUID(), tenant, id, a.chargeId(), a.amount());
        }
        return new PaymentResult(id, amount, false);
    }

    void audit(Caller c, String action, String entity, UUID id, String detail) {
        audit.record(c.userId(), action, entity, String.valueOf(id), detail == null ? "{}" : detail);
    }

    static BigDecimal money(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_EVEN); }
}
