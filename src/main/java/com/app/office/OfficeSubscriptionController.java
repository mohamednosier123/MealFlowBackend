package com.app.office;

import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Coffee and water as a monthly contract between the company and a supplier: the administrator agrees the item, the monthly
 * quantity, the price and the delivery day; the scheduler raises the month's order; the office boy confirms what arrived; the
 * invoice lands on the company account. Employees order nothing here - this is a supply contract, not a shop.
 */
@RestController
@RequestMapping("/api/v1/office")
class OfficeSubscriptionController {

    record OfficeSubscriptionCreateRequest(@NotNull UUID productId, @NotBlank @Size(max = 160) String vendorName, @Min(1) @Max(10000) int quantity,
                         @NotNull @DecimalMin("0") @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal unitPrice, @Min(1) @Max(28) int deliveryDay, @NotNull UUID locationId,
                         UUID providerEmployeeId, @Size(max = 500) String note, LocalDate startsOn, LocalDate endsOn) {}

    record PatchRequest(@Size(max = 160) String vendorName, @Min(1) @Max(10000) Integer quantity, @DecimalMin("0") @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal unitPrice,
                        @Min(1) @Max(28) Integer deliveryDay, UUID providerEmployeeId, @Size(max = 500) String note, String status, LocalDate endsOn,
                        /** true runs the contract, false ends it: the same thing as status, said the way a screen says it. */
                        Boolean active) {}

    record ConfirmRequest(@Min(0) int deliveredQuantity, @Size(max = 500) String photoUrl, @Size(max = 300) String note) {}

    record ReasonRequest(@Size(max = 300) String reason) {}

    record PayRequest(@Size(max = 12) String method, @Size(max = 180) String reference) {}

    record SubscriptionView(UUID id, UUID productId, String product, String vendorName, int quantity, BigDecimal unitPrice, BigDecimal monthlyValue, int deliveryDay,
                            UUID locationId, String locationName, UUID providerEmployeeId, String providerName, String status, LocalDate startsOn, LocalDate endsOn,
                            LocalDate nextDeliveryOn, String note) {}

    record DeliveryView(UUID id, UUID subscriptionId, String product, String vendorName, String month, LocalDate dueOn, String status, int orderedQuantity,
                        Integer deliveredQuantity, BigDecimal unitPrice, BigDecimal invoicedAmount, UUID invoiceId, String invoiceNumber, String invoiceStatus,
                        String photoUrl, String note, UUID confirmedBy, OffsetDateTime confirmedAt, String locationName) {}

    record InvoiceView(UUID id, String number, String product, String vendorName, String month, LocalDate issuedOn, BigDecimal amount, String status, OffsetDateTime paidAt) {}

    record AccountEntry(UUID id, String kind, BigDecimal amount, String memo, OffsetDateTime at) {}

    record CompanyAccount(BigDecimal balance, BigDecimal invoiced, BigDecimal paid, List<AccountEntry> entries) {}

    private final OfficeSupport s;
    private final OfficeSubscriptions subscriptions;
    private final JdbcTemplate db;

    OfficeSubscriptionController(OfficeSupport s, OfficeSubscriptions subscriptions, JdbcTemplate db) {
        this.s = s;
        this.subscriptions = subscriptions;
        this.db = db;
    }

    // ---- administrator: the contracts

    @PostMapping("/admin/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    SubscriptionView create(@Valid @RequestBody OfficeSubscriptionCreateRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        s.requireEnabled(c.tenant());
        s.requireLocation(c.tenant(), r.locationId());
        String product = db.query("select name from office.products where tenant_id=? and id=?", (rs, n) -> rs.getString(1), c.tenant(), r.productId())
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Product not found"));
        if (r.providerEmployeeId() != null) requireProvider(c.tenant(), r.providerEmployeeId());
        // A subscription that began in the past would be raised with deliveries already owed; both dates must be coming.
        if (r.startsOn() != null && r.startsOn().isBefore(LocalDate.now()))
            throw new com.app.shared.DomainException("SUBSCRIPTION_START_IN_PAST: " + r.startsOn() + " has already passed; pick today or a coming day");
        if (r.endsOn() != null && r.endsOn().isBefore(LocalDate.now()))
            throw new com.app.shared.DomainException("SUBSCRIPTION_END_IN_PAST: " + r.endsOn() + " has already passed; pick today or a coming day");

        UUID id = UUID.randomUUID();
        db.update("insert into office.subscriptions(id,tenant_id,product_id,vendor_name,quantity,unit_price,delivery_day,location_id,provider_employee_id,status,starts_on,ends_on,note,created_by) "
                        + "values (?,?,?,?,?,?,?,?,?, 'ACTIVE',?,?,?,?)",
                id, c.tenant(), r.productId(), r.vendorName().trim(), r.quantity(), OfficeSupport.money(r.unitPrice()), r.deliveryDay(), r.locationId(),
                r.providerEmployeeId(), r.startsOn() == null ? LocalDate.now() : r.startsOn(), r.endsOn(), r.note(), c.userId());
        s.audit(c, "OFFICE_SUBSCRIPTION_CREATED", "OFFICE_SUBSCRIPTION", id,
                "{\"product\":\"" + product + "\",\"quantity\":" + r.quantity() + ",\"price\":\"" + r.unitPrice().toPlainString() + "\"}");
        return one(c.tenant(), id);
    }

    @GetMapping("/admin/subscriptions")
    List<SubscriptionView> list(@RequestParam(required = false) String status, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        String filter = status == null || status.isBlank() ? null : status.toUpperCase();
        return db.query("select s.id,s.product_id,p.name,s.vendor_name,s.quantity,s.unit_price,s.delivery_day,s.location_id,l.name,s.provider_employee_id,e.full_name,"
                        + "s.status,s.starts_on,s.ends_on,s.note from office.subscriptions s join office.products p on p.id=s.product_id "
                        + "join office.locations l on l.id=s.location_id left join company.employees e on e.id=s.provider_employee_id "
                        + "where s.tenant_id=? and (?::text is null or s.status=?) order by s.status, p.name", this::subscription, c.tenant(), filter, filter);
    }

    @GetMapping("/admin/subscriptions/{id}")
    SubscriptionView one(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        return one(s.admin(jwt, auth).tenant(), id);
    }

    @PatchMapping("/admin/subscriptions/{id}")
    @Transactional
    SubscriptionView update(@PathVariable UUID id, @Valid @RequestBody PatchRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        SubscriptionView before = one(c.tenant(), id);
        // "active: false" is a way of saying ENDED, and INACTIVE/CANCELLED are the words people use for the same thing.
        // They used to be accepted and silently ignored, which told the caller the contract stopped when it had not.
        String asked = r.status();
        if ((asked == null || asked.isBlank()) && r.active() != null) asked = r.active() ? "ACTIVE" : "ENDED";
        String status = asked == null || asked.isBlank() ? before.status() : asked.trim().toUpperCase();
        status = switch (status) {
            case "INACTIVE", "CANCELLED", "CANCELED" -> "ENDED";
            default -> status;
        };
        if (!List.of("ACTIVE", "PAUSED", "ENDED").contains(status))
            throw new DomainException("STATUS_INVALID: a contract is ACTIVE, PAUSED or ENDED; " + asked + " is none of them");
        boolean changesSomething = r.vendorName() != null || r.quantity() != null || r.unitPrice() != null || r.deliveryDay() != null
                || r.providerEmployeeId() != null || r.note() != null || r.endsOn() != null || !status.equals(before.status());
        if (!changesSomething)
            throw new ConflictException("NOTHING_TO_CHANGE: the request carried nothing this contract can change");
        if (r.providerEmployeeId() != null) requireProvider(c.tenant(), r.providerEmployeeId());
        db.update("update office.subscriptions set vendor_name=coalesce(?,vendor_name),quantity=coalesce(?,quantity),unit_price=coalesce(?,unit_price),"
                        + "delivery_day=coalesce(?,delivery_day),provider_employee_id=coalesce(?,provider_employee_id),note=coalesce(?,note),status=?,ends_on=coalesce(?,ends_on),"
                        + "updated_at=now() where tenant_id=? and id=?",
                r.vendorName() == null ? null : r.vendorName().trim(), r.quantity(), r.unitPrice() == null ? null : OfficeSupport.money(r.unitPrice()),
                r.deliveryDay(), r.providerEmployeeId(), r.note(), status, r.endsOn(), c.tenant(), id);
        s.audit(c, "OFFICE_SUBSCRIPTION_UPDATED", "OFFICE_SUBSCRIPTION", id,
                "{\"status\":\"" + status + "\",\"quantity\":" + (r.quantity() == null ? before.quantity() : r.quantity()) + "}");
        return one(c.tenant(), id);
    }

    record CancelRequest(@Size(max = 300) String reason) {}

    /**
     * Ending a contract on purpose. The reason is on record and the contract ends today: the deliveries already raised
     * stay, because the food was ordered and has to be paid for.
     */
    @PostMapping("/admin/subscriptions/{id}/cancel")
    @Transactional
    SubscriptionView cancel(@PathVariable UUID id, @RequestBody(required = false) CancelRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        SubscriptionView before = one(c.tenant(), id);
        if ("ENDED".equals(before.status())) throw new ConflictException("ALREADY_ENDED: this contract was ended already");
        db.update("update office.subscriptions set status='ENDED',ends_on=coalesce(ends_on,current_date),updated_at=now() where tenant_id=? and id=?", c.tenant(), id);
        s.audit(c, "OFFICE_SUBSCRIPTION_CANCELLED", "OFFICE_SUBSCRIPTION", id,
                "{\"reason\":\"" + (r == null || r.reason() == null ? "" : r.reason().trim().replace("\"", "'")) + "\"}");
        return one(c.tenant(), id);
    }

    /** Raises this month's order now instead of waiting for the scheduler's run: useful when the day was missed or for a demo. */
    @PostMapping("/admin/subscriptions/{id}/raise")
    @Transactional
    DeliveryView raiseNow(@PathVariable UUID id, @RequestParam(required = false) String month, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        LocalDate target = month == null || month.isBlank() ? LocalDate.now() : YearMonth.parse(month).atDay(1);
        var raised = subscriptions.raise(c.tenant(), id, target, c.userId());
        if (raised.isEmpty()) throw new ConflictException("NOTHING_TO_RAISE: the contract is not running this month, or this month's order already exists");
        return loadDelivery(c.tenant(), raised.get());
    }

    // ---- administrator: deliveries, invoices, the company account

    @GetMapping("/admin/subscriptions/deliveries")
    List<DeliveryView> deliveries(@RequestParam(required = false) String status, @RequestParam(required = false) String month,
                                  @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        String filter = status == null || status.isBlank() ? null : status.toUpperCase();
        LocalDate period = month == null || month.isBlank() ? null : YearMonth.parse(month).atDay(1);
        return db.query(DELIVERY_SELECT + "where d.tenant_id=? and (?::text is null or d.status=?) and (?::date is null or d.period_month=?) order by d.due_on desc limit 200",
                this::delivery, c.tenant(), filter, filter, period, period);
    }

    @GetMapping("/admin/subscriptions/invoices")
    List<InvoiceView> invoices(@RequestParam(required = false) String status, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        String filter = status == null || status.isBlank() ? null : status.toUpperCase();
        return db.query("select i.id,i.number,p.name,s.vendor_name,to_char(d.period_month,'YYYY-MM'),i.issued_on,i.amount,i.status,i.paid_at "
                        + "from office.subscription_invoices i join office.subscription_deliveries d on d.id=i.delivery_id "
                        + "join office.subscriptions s on s.id=i.subscription_id join office.products p on p.id=s.product_id "
                        + "where i.tenant_id=? and (?::text is null or i.status=?) order by i.issued_on desc, i.created_at desc limit 200",
                (rs, n) -> new InvoiceView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class), OfficeSupport.money(rs.getBigDecimal(7)), rs.getString(8), rs.getObject(9, OffsetDateTime.class)),
                c.tenant(), filter, filter);
    }

    @PostMapping("/admin/subscriptions/invoices/{id}/pay")
    @Transactional
    InvoiceView pay(@PathVariable UUID id, @RequestBody(required = false) PayRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = finance(jwt, auth);
        subscriptions.payInvoice(c.tenant(), id, r == null ? null : r.method(), r == null ? null : r.reference(), c.userId());
        return db.query("select i.id,i.number,p.name,s.vendor_name,to_char(d.period_month,'YYYY-MM'),i.issued_on,i.amount,i.status,i.paid_at "
                        + "from office.subscription_invoices i join office.subscription_deliveries d on d.id=i.delivery_id "
                        + "join office.subscriptions s on s.id=i.subscription_id join office.products p on p.id=s.product_id where i.tenant_id=? and i.id=?",
                (rs, n) -> new InvoiceView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class), OfficeSupport.money(rs.getBigDecimal(7)), rs.getString(8), rs.getObject(9, OffsetDateTime.class)),
                c.tenant(), id).stream().findFirst().orElseThrow(() -> new NotFoundException("Invoice not found"));
    }

    /** The company's own account: what it owes for subscriptions and what it has paid. */
    @GetMapping("/admin/company-account")
    CompanyAccount companyAccount(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = finance(jwt, auth);
        List<AccountEntry> entries = db.query("select id,kind,amount,memo,created_at from office.company_account_entries where tenant_id=? order by created_at desc limit 200",
                (rs, n) -> new AccountEntry((UUID) rs.getObject(1), rs.getString(2), OfficeSupport.money(rs.getBigDecimal(3)), rs.getString(4), rs.getObject(5, OffsetDateTime.class)),
                c.tenant());
        BigDecimal invoiced = db.queryForObject("select coalesce(sum(amount),0) from office.company_account_entries where tenant_id=? and kind='INVOICE'", BigDecimal.class, c.tenant());
        BigDecimal paid = db.queryForObject("select coalesce(-sum(amount),0) from office.company_account_entries where tenant_id=? and kind='PAYMENT'", BigDecimal.class, c.tenant());
        return new CompanyAccount(subscriptions.companyBalance(c.tenant()), OfficeSupport.money(invoiced), OfficeSupport.money(paid), entries);
    }

    // ---- the office boy: what is waiting for him

    @GetMapping("/provider/subscriptions/deliveries")
    List<DeliveryView> myDeliveries(@RequestParam(required = false) String status, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        String filter = status == null || status.isBlank() ? "OPEN" : status.toUpperCase();
        if (c.admin()) {
            return db.query(DELIVERY_SELECT + "where d.tenant_id=? and (?::text is null or d.status=?) order by d.due_on limit 200", this::delivery, c.tenant(), filter, filter);
        }
        return db.query(DELIVERY_SELECT + "where d.tenant_id=? and (?::text is null or d.status=?) and (s.provider_employee_id is null or s.provider_employee_id=?) and "
                        + OfficeSupport.providerSees("s") + " order by d.due_on limit 200",
                this::delivery, c.tenant(), filter, filter, c.employeeId(), c.employeeId(), c.employeeId());
    }

    /** What the office boy actually received. This is what moves the pantry stock and what the company is invoiced for. */
    @PostMapping("/provider/subscriptions/deliveries/{id}/confirm")
    @Transactional
    DeliveryView confirm(@PathVariable UUID id, @Valid @RequestBody ConfirmRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        requireReceiver(c, id);
        subscriptions.confirm(c.tenant(), id, r.deliveredQuantity(), r.photoUrl(), r.note(), c.userId());
        return loadDelivery(c.tenant(), id);
    }

    @PostMapping("/provider/subscriptions/deliveries/{id}/skip")
    @Transactional
    DeliveryView skip(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        requireReceiver(c, id);
        subscriptions.skip(c.tenant(), id, r == null ? null : r.reason(), c.userId());
        return loadDelivery(c.tenant(), id);
    }

    // ---- helpers

    /** Paying the company's invoice is an administrator's or the finance team's job, not the office boy's. */
    private OfficeSupport.Caller finance(Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        if (!c.finance()) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "Administrators and finance only");
        return c;
    }

    private static final String DELIVERY_SELECT = "select d.id,d.subscription_id,p.name,s.vendor_name,to_char(d.period_month,'YYYY-MM'),d.due_on,d.status,d.ordered_quantity,"
            + "d.delivered_quantity,d.unit_price,i.amount,i.id,i.number,i.status,d.delivery_photo_url,d.note,d.confirmed_by,d.confirmed_at,l.name "
            + "from office.subscription_deliveries d join office.subscriptions s on s.id=d.subscription_id join office.products p on p.id=s.product_id "
            + "join office.locations l on l.id=s.location_id left join office.subscription_invoices i on i.delivery_id=d.id ";

    private SubscriptionView subscription(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        int day = rs.getInt(7);
        LocalDate startsOn = rs.getObject(13, LocalDate.class);
        LocalDate endsOn = rs.getObject(14, LocalDate.class);
        BigDecimal unitPrice = OfficeSupport.money(rs.getBigDecimal(6));
        return new SubscriptionView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getInt(5), unitPrice,
                OfficeSupport.money(unitPrice.multiply(BigDecimal.valueOf(rs.getInt(5)))), day, (UUID) rs.getObject(8), rs.getString(9),
                (UUID) rs.getObject(10), rs.getString(11), rs.getString(12), startsOn, endsOn, nextDelivery(day, startsOn, endsOn), rs.getString(15));
    }

    private DeliveryView delivery(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new DeliveryView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate.class),
                rs.getString(7), rs.getInt(8), rs.getObject(9, Integer.class), OfficeSupport.money(rs.getBigDecimal(10)),
                rs.getBigDecimal(11) == null ? null : OfficeSupport.money(rs.getBigDecimal(11)), (UUID) rs.getObject(12), rs.getString(13), rs.getString(14),
                rs.getString(15), rs.getString(16), (UUID) rs.getObject(17), rs.getObject(18, OffsetDateTime.class), rs.getString(19));
    }

    private SubscriptionView one(UUID tenant, UUID id) {
        return db.query("select s.id,s.product_id,p.name,s.vendor_name,s.quantity,s.unit_price,s.delivery_day,s.location_id,l.name,s.provider_employee_id,e.full_name,"
                        + "s.status,s.starts_on,s.ends_on,s.note from office.subscriptions s join office.products p on p.id=s.product_id "
                        + "join office.locations l on l.id=s.location_id left join company.employees e on e.id=s.provider_employee_id where s.tenant_id=? and s.id=?",
                this::subscription, tenant, id).stream().findFirst().orElseThrow(() -> new NotFoundException("Subscription not found"));
    }

    private DeliveryView loadDelivery(UUID tenant, UUID id) {
        return db.query(DELIVERY_SELECT + "where d.tenant_id=? and d.id=?", this::delivery, tenant, id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Delivery not found"));
    }

    /** The office boy who may confirm this delivery: the one named on the contract, or anyone serving its location. */
    private void requireReceiver(OfficeSupport.Caller c, UUID deliveryId) {
        if (c.admin()) return;
        var row = db.query("select s.provider_employee_id,s.location_id from office.subscription_deliveries d join office.subscriptions s on s.id=d.subscription_id where d.tenant_id=? and d.id=?",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)}, c.tenant(), deliveryId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Delivery not found"));
        UUID named = (UUID) row[0], location = (UUID) row[1];
        boolean namedMe = named != null && named.equals(c.employeeId());
        boolean serves = named == null && s.providersFor(c.tenant(), location).contains(c.employeeId());
        if (!namedMe && !serves) throw new NotFoundException("Delivery not found");
    }

    private void requireProvider(UUID tenant, UUID employeeId) {
        Integer n = db.queryForObject("select count(*) from office.providers where tenant_id=? and employee_id=? and active", Integer.class, tenant, employeeId);
        if (n == null || n == 0) throw new DomainException("PROVIDER_INVALID: choose an active office boy");
    }

    /** The next delivery the contract will raise, for the list screen. */
    private LocalDate nextDelivery(int day, LocalDate startsOn, LocalDate endsOn) {
        LocalDate today = LocalDate.now();
        LocalDate candidate = OfficeSubscriptionRules.deliveryDate(YearMonth.from(today), day);
        if (candidate.isBefore(today) || candidate.isBefore(startsOn)) candidate = OfficeSubscriptionRules.deliveryDate(YearMonth.from(today).plusMonths(1), day);
        if (candidate.isBefore(startsOn)) candidate = OfficeSubscriptionRules.deliveryDate(YearMonth.from(startsOn), day);
        if (endsOn != null && candidate.isAfter(endsOn)) return null;
        return candidate;
    }
}
