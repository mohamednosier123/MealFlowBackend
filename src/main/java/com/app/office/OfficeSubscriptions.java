package com.app.office;

import com.app.audit.AuditService;
import com.app.company.EmployeeView;
import com.app.identity.Role;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The money and stock side of a coffee and water contract, shared by the administrator's endpoints and the monthly scheduler:
 * raising this month's order, confirming what arrived (which is what moves the pantry stock), invoicing the company, and recording
 * what the company paid. Nothing here touches an employee's tab: the company is the buyer.
 */
@Component
class OfficeSubscriptions {

    record Contract(UUID subscriptionId, UUID productId, String product, String vendorName, int quantity, BigDecimal unitPrice, int deliveryDay,
                    UUID locationId, UUID providerEmployeeId, String status, LocalDate startsOn, LocalDate endsOn) {}

    record Delivery(UUID id, UUID subscriptionId, UUID productId, String product, String vendorName, String periodMonth, LocalDate dueOn, String status,
                    int orderedQuantity, Integer deliveredQuantity, BigDecimal unitPrice, String deliveryPhotoUrl, String note, UUID confirmedBy, OffsetDateTime confirmedAt) {}

    private final JdbcTemplate db;
    private final OfficeSupport s;
    private final AuditService audit;
    private final java.time.ZoneId zone;

    OfficeSubscriptions(JdbcTemplate db, OfficeSupport s, AuditService audit, @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.db = db;
        this.s = s;
        this.audit = audit;
        this.zone = java.time.ZoneId.of(zone);
    }

    // ---- raising the month's order

    /** Raises the delivery of [month] for one contract. Returns empty when the contract is not running or the month was already raised. */
    @Transactional
    Optional<UUID> raise(UUID tenant, UUID subscriptionId, LocalDate month, UUID by) {
        Contract c = contract(tenant, subscriptionId);
        LocalDate period = OfficeSubscriptionRules.periodMonth(month);
        LocalDate due = OfficeSubscriptionRules.deliveryDate(YearMonth.from(period), c.deliveryDay());
        if (!OfficeSubscriptionRules.covers(c.status(), c.startsOn(), c.endsOn(), due)) return Optional.empty();

        UUID id = UUID.randomUUID();
        List<UUID> inserted = db.query("insert into office.subscription_deliveries(id,tenant_id,subscription_id,period_month,due_on,status,ordered_quantity,unit_price) "
                        + "values (?,?,?,?,?,'OPEN',?,?) on conflict (tenant_id,subscription_id,period_month) do nothing returning id",
                (rs, n) -> (UUID) rs.getObject(1), id, tenant, subscriptionId, period, due, c.quantity(), c.unitPrice());
        if (inserted.isEmpty()) return Optional.empty();     // this month is already on the office boy's list

        String qty = c.quantity() + " x " + c.product();
        notifyReceivers(tenant, c, "This month's coffee and water order", "طلب الشهر للقهوة والمياه",
                c.vendorName() + " - " + qty, c.vendorName() + " - " + qty, id);
        notifyAdmins(tenant, "Subscription order raised", "تم إنشاء طلب الاشتراك الشهري",
                c.product() + " - " + c.quantity() + " from " + c.vendorName(), c.product() + " - " + c.quantity() + " من " + c.vendorName(), id);
        audit.record(by, "OFFICE_SUBSCRIPTION_RAISED", "OFFICE_SUBSCRIPTION_DELIVERY", id.toString(),
                "{\"subscription\":\"" + subscriptionId + "\",\"month\":\"" + period + "\",\"quantity\":" + c.quantity() + "}");
        return Optional.of(id);
    }

    /** The scheduler's entry point: raises this month's order when the contract's day has come and the month has nothing yet. */
    @Transactional
    Optional<UUID> raiseIfDue(UUID tenant, UUID subscriptionId, LocalDate today) {
        Contract c = contract(tenant, subscriptionId);
        LocalDate period = OfficeSubscriptionRules.periodMonth(today);
        Integer raised = db.queryForObject("select count(*) from office.subscription_deliveries where tenant_id=? and subscription_id=? and period_month=?",
                Integer.class, tenant, subscriptionId, period);
        if (!OfficeSubscriptionRules.dueThisMonth(c.deliveryDay(), today, raised != null && raised > 0)) return Optional.empty();
        return raise(tenant, subscriptionId, period, null);
    }

    // ---- what actually arrived

    /** The office boy's confirmation. It is what moves the pantry stock and what the company is invoiced for; a short delivery is invoiced short. */
    @Transactional
    Optional<UUID> confirm(UUID tenant, UUID deliveryId, int deliveredQuantity, String photoUrl, String note, UUID by) {
        Delivery d = delivery(tenant, deliveryId);
        if (!OfficeSubscriptionRules.open(d.status())) throw new ConflictException("INVALID_TRANSITION: the delivery is " + d.status());
        if (!OfficeSubscriptionRules.believableQuantity(deliveredQuantity, d.orderedQuantity()))
            throw new DomainException("QUANTITY_NOT_BELIEVABLE: " + deliveredQuantity + " against " + d.orderedQuantity() + " ordered");

        db.update("update office.subscription_deliveries set status='CONFIRMED',delivered_quantity=?,delivery_photo_url=coalesce(?,delivery_photo_url),"
                        + "note=coalesce(?,note),confirmed_by=?,confirmed_at=now() where tenant_id=? and id=?",
                deliveredQuantity, photoUrl, note, by, tenant, deliveryId);

        // the delivery is the pantry's supply: what arrived goes into stock, and the employees' own orders take it out again
        if (deliveredQuantity > 0) s.restoreStock(tenant, d.productId(), deliveredQuantity, "RESTOCK", "SUBSCRIPTION", deliveryId, by);

        BigDecimal amount = OfficeSubscriptionRules.invoiceAmount(deliveredQuantity, d.unitPrice());
        if (amount.signum() <= 0) {
            audit.record(by, "OFFICE_SUBSCRIPTION_DELIVERED", "OFFICE_SUBSCRIPTION_DELIVERY", deliveryId.toString(), "{\"quantity\":0}");
            notifyAdmins(tenant, "Subscription delivery: nothing arrived", "تسليم الاشتراك: لم يصل شيء",
                    d.product() + " - nothing delivered, nothing invoiced", d.product() + " - لم يصل شيء ولم تُصدر فاتورة", deliveryId);
            return Optional.empty();
        }

        UUID invoiceId = UUID.randomUUID();
        String number = "SUB-" + d.periodMonth().replace("-", "") + "-" + invoiceId.toString().substring(0, 6).toUpperCase();
        db.update("insert into office.subscription_invoices(id,tenant_id,subscription_id,delivery_id,number,issued_on,amount,currency,status) values (?,?,?,?,?,?,?,'EGP','ISSUED')",
                invoiceId, tenant, d.subscriptionId(), deliveryId, number, LocalDate.now(zone), amount);
        postCompanyEntry(tenant, "INVOICE", amount, "INVOICE", invoiceId, "subscription-invoice:" + invoiceId,
                "Subscription " + d.vendorName() + " - " + d.product() + " " + d.periodMonth().substring(0, 7), by);
        // the platform earns on the company side only: a rate on what the company is invoiced, from the company settings
        s.recordPlatformFee(tenant, "COMPANY", "SUBSCRIPTION", invoiceId, amount, s.settings(tenant).platformRateCompany());

        audit.record(by, "OFFICE_SUBSCRIPTION_CONFIRMED", "OFFICE_SUBSCRIPTION_DELIVERY", deliveryId.toString(),
                "{\"delivered\":" + deliveredQuantity + ",\"ordered\":" + d.orderedQuantity() + ",\"invoice\":\"" + invoiceId + "\",\"amount\":\"" + amount.toPlainString() + "\"}");
        notifyAdmins(tenant, "Subscription invoice " + number, "فاتورة الاشتراك " + number,
                d.product() + " - " + deliveredQuantity + " delivered - " + amount.toPlainString() + " EGP on the company account",
                d.product() + " - تم تسليم " + deliveredQuantity + " - " + amount.toPlainString() + " جنيه على حساب الشركة", invoiceId);
        return Optional.of(invoiceId);
    }

    /** Nothing arrived, or the delivery did not happen: the month is closed and the company owes nothing. */
    @Transactional
    void skip(UUID tenant, UUID deliveryId, String note, UUID by) {
        Delivery d = delivery(tenant, deliveryId);
        if (!OfficeSubscriptionRules.open(d.status())) throw new ConflictException("INVALID_TRANSITION: the delivery is " + d.status());
        db.update("update office.subscription_deliveries set status='SKIPPED',note=coalesce(?,note),confirmed_by=?,confirmed_at=now() where tenant_id=? and id=?", note, by, tenant, deliveryId);
        audit.record(by, "OFFICE_SUBSCRIPTION_SKIPPED", "OFFICE_SUBSCRIPTION_DELIVERY", deliveryId.toString(), "{\"note\":\"" + (note == null ? "" : note) + "\"}");
        notifyAdmins(tenant, "Subscription delivery skipped", "تم تخطي تسليم الاشتراك",
                d.product() + " - " + d.periodMonth().substring(0, 7) + " was not delivered", d.product() + " - لم يتم التسليم", deliveryId);
    }

    // ---- the company account

    /** Records what the company paid. Repeating it changes nothing: the invoice is paid once. */
    @Transactional
    void payInvoice(UUID tenant, UUID invoiceId, String method, String reference, UUID by) {
        var row = db.query("select amount,status,number from office.subscription_invoices where tenant_id=? and id=? for update",
                (rs, n) -> new Object[]{rs.getBigDecimal(1), rs.getString(2), rs.getString(3)}, tenant, invoiceId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Invoice not found"));
        BigDecimal amount = (BigDecimal) row[0];
        String status = (String) row[1];
        if ("PAID".equals(status))
            throw new ConflictException("ALREADY_PAID: invoice " + row[2] + " was already paid; paying it again would take the money twice");
        if ("VOID".equals(status)) throw new ConflictException("INVALID_TRANSITION: the invoice is void");
        String m = method == null || method.isBlank() ? "TRANSFER" : method.toUpperCase(java.util.Locale.ROOT);
        if (!List.of("TRANSFER", "CASH", "CHEQUE").contains(m)) throw new DomainException("PAYMENT_METHOD_NOT_ALLOWED: " + method);

        postCompanyEntry(tenant, "PAYMENT", amount.negate(), "INVOICE", invoiceId, "subscription-payment:" + invoiceId,
                "Paid invoice " + row[2] + (reference == null || reference.isBlank() ? "" : " - " + reference), by);
        db.update("update office.subscription_invoices set status='PAID',paid_at=now() where tenant_id=? and id=?", tenant, invoiceId);
        audit.record(by, "OFFICE_SUBSCRIPTION_INVOICE_PAID", "OFFICE_SUBSCRIPTION_INVOICE", invoiceId.toString(),
                "{\"amount\":\"" + amount.toPlainString() + "\",\"method\":\"" + m + "\"}");
    }

    BigDecimal companyBalance(UUID tenant) {
        return OfficeSupport.money(db.queryForObject("select coalesce(sum(amount),0) from office.company_account_entries where tenant_id=?", BigDecimal.class, tenant));
    }

    /** One append-only entry on the company account. The key makes a retry a no-op. */
    private void postCompanyEntry(UUID tenant, String kind, BigDecimal amount, String refType, UUID refId, String key, String memo, UUID by) {
        db.update("insert into office.company_account_entries(id,tenant_id,kind,amount,ref_type,ref_id,idempotency_key,memo,created_by) values (?,?,?,?,?,?,?,?,?) "
                + "on conflict (tenant_id,idempotency_key) do nothing", UUID.randomUUID(), tenant, kind, amount, refType, refId, key, memo, by);
    }

    // ---- reading one contract or delivery, and who hears about it

    private Contract contract(UUID tenant, UUID subscriptionId) {
        return db.query("select s.id,s.product_id,p.name,s.vendor_name,s.quantity,s.unit_price,s.delivery_day,s.location_id,s.provider_employee_id,s.status,s.starts_on,s.ends_on "
                        + "from office.subscriptions s join office.products p on p.id=s.product_id where s.tenant_id=? and s.id=? for update of s",
                (rs, n) -> new Contract((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getBigDecimal(6), rs.getInt(7),
                        (UUID) rs.getObject(8), (UUID) rs.getObject(9), rs.getString(10), rs.getObject(11, LocalDate.class), rs.getObject(12, LocalDate.class)),
                tenant, subscriptionId).stream().findFirst().orElseThrow(() -> new NotFoundException("Subscription not found"));
    }

    private Delivery delivery(UUID tenant, UUID deliveryId) {
        return db.query("select d.id,d.subscription_id,s.product_id,p.name,s.vendor_name,to_char(d.period_month,'YYYY-MM'),d.due_on,d.status,d.ordered_quantity,d.delivered_quantity,"
                        + "d.unit_price,d.delivery_photo_url,d.note,d.confirmed_by,d.confirmed_at from office.subscription_deliveries d "
                        + "join office.subscriptions s on s.id=d.subscription_id join office.products p on p.id=s.product_id where d.tenant_id=? and d.id=? for update of d",
                (rs, n) -> new Delivery((UUID) rs.getObject(1), (UUID) rs.getObject(2), (UUID) rs.getObject(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getObject(7, LocalDate.class), rs.getString(8), rs.getInt(9), rs.getObject(10, Integer.class), rs.getBigDecimal(11), rs.getString(12),
                        rs.getString(13), (UUID) rs.getObject(14), rs.getObject(15, OffsetDateTime.class)), tenant, deliveryId)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Delivery not found"));
    }

    /** The office boy who receives this contract: the one named on it, or whoever serves its location. */
    private void notifyReceivers(UUID tenant, Contract c, String titleEn, String titleAr, String bodyEn, String bodyAr, UUID deliveryId) {
        List<UUID> who = c.providerEmployeeId() != null ? List.of(c.providerEmployeeId()) : s.providersFor(tenant, c.locationId());
        s.notify(tenant, who, titleEn, titleAr, bodyEn, bodyAr, "OFFICE_SUBSCRIPTION", deliveryId);
    }

    private void notifyAdmins(UUID tenant, String titleEn, String titleAr, String bodyEn, String bodyAr, UUID target) {
        List<UUID> admins = s.company.employeesWithRole(tenant, Role.COMPANY_ADMIN).stream().map(EmployeeView::id).toList();
        s.notify(tenant, admins, titleEn, titleAr, bodyEn, bodyAr, "OFFICE_SUBSCRIPTION", target);
    }
}
