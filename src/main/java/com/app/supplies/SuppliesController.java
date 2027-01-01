package com.app.supplies;

import com.app.audit.AuditService;
import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Office stock bought from a registered supplier: tea, sugar, paper, desk supplies. One purchase is one bill from that
 * supplier, and the supplies settlement collects the bills of a period, so a monthly order and a one-off errand are the
 * same thing to the money.
 *
 * <p>Recording one takes two facts - who it was bought from and how much - because a purchase the office cannot enter is
 * a purchase nobody settles. The rest (what it was, a note) is optional.
 *
 * <p>Who records it: the service coordinator, or an administrator, on the company's side; or the supplier himself,
 * saying what he delivered. A supplier only ever records his own deliveries: the supplier comes from his own account,
 * never from the request, so he cannot bill the company for somebody else's stock.
 */
@RestController
@RequestMapping("/api/v1/supplies")
class SuppliesController {

    record PurchaseRequest(UUID vendorId, LocalDate purchasedOn, @NotNull @DecimalMin("0.01") @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal amount,
                           @Size(max = 200) String item, @Size(max = 500) String note, @Size(max = 120) String idempotencyKey) {}

    /** One bill. [settled] says whether it is already inside a supplies settlement, so a screen never offers it twice. */
    record PurchaseView(UUID id, UUID vendorId, String vendorName, LocalDate purchasedOn, BigDecimal amount, String item, String note,
                        boolean settled, boolean recordedBySupplier, OffsetDateTime createdAt) {}

    private static final String SELECT = """
            select p.id, p.vendor_id, p.vendor_name, p.purchased_on, p.amount, p.item, p.note, p.recorded_by_supplier, p.created_at,
                   exists (select 1 from vendor_settlement_orders o where o.source_type = 'SUPPLIES' and o.source_id = p.id) settled
              from office.supplies_purchases p
            """;

    private final JdbcTemplate db;
    private final AuditService audit;
    private final ZoneId zone;

    SuppliesController(JdbcTemplate db, AuditService audit, @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.db = db;
        this.audit = audit;
        this.zone = ZoneId.of(zone);
    }

    /** The coordinator, or an administrator, records what the company bought from a supplier of office stock. */
    @PostMapping("/purchases")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('SERVICE_COORDINATOR','COMPANY_ADMIN','SUPER_ADMIN')")
    @Transactional
    PurchaseView record(@Valid @RequestBody PurchaseRequest r, @AuthenticationPrincipal Jwt jwt) {
        if (r.vendorId() == null)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "SUPPLIER_REQUIRED: choose the supplier this was bought from");
        return save(r.vendorId(), r, UUID.fromString(jwt.getSubject()), false);
    }

    /** The supplier records what he delivered, so the bill does not wait for the office to enter it. */
    @PostMapping("/purchases/mine")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('VENDOR_MANAGER')")
    @Transactional
    PurchaseView recordMine(@Valid @RequestBody PurchaseRequest r, @AuthenticationPrincipal Jwt jwt) {
        UUID actor = UUID.fromString(jwt.getSubject());
        return save(mySuppliesVendor(actor), r, actor, true);
    }

    /** What the company bought, newest first. A supplier narrows it to his own bills. */
    @GetMapping("/purchases")
    @PreAuthorize("hasAnyRole('SERVICE_COORDINATOR','COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    List<PurchaseView> list(@RequestParam(required = false) UUID vendorId, @RequestParam(required = false) LocalDate from,
                            @RequestParam(required = false) LocalDate to) {
        return query(TenantContext.require(), vendorId, from, to);
    }

    /** The supplier's own bills. An account that does not manage a supplier of office stock is told so, not shown an empty list. */
    @GetMapping("/purchases/mine")
    @PreAuthorize("hasRole('VENDOR_MANAGER')")
    List<PurchaseView> mine(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                            @AuthenticationPrincipal Jwt jwt) {
        return query(TenantContext.require(), mySuppliesVendor(UUID.fromString(jwt.getSubject())), from, to);
    }

    private List<PurchaseView> query(UUID tenant, UUID vendorId, LocalDate from, LocalDate to) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder(SELECT).append(" where p.tenant_id = ?");
        args.add(tenant);
        if (vendorId != null) { sql.append(" and p.vendor_id = ?"); args.add(vendorId); }
        if (from != null) { sql.append(" and p.purchased_on >= ?"); args.add(from); }
        if (to != null) { sql.append(" and p.purchased_on <= ?"); args.add(to); }
        sql.append(" order by p.purchased_on desc, p.created_at desc limit 200");
        return db.query(sql.toString(), this::map, args.toArray());
    }

    private PurchaseView save(UUID vendorId, PurchaseRequest r, UUID actor, boolean bySupplier) {
        UUID tenant = TenantContext.require();
        String vendorName = suppliesVendorName(tenant, vendorId);
        LocalDate today = LocalDate.now(zone);
        LocalDate on = r.purchasedOn() == null ? today : r.purchasedOn();
        // A purchase that has not happened yet is not a bill: it would sit in a settlement for money nobody has spent.
        if (on.isAfter(today))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "SUPPLIES_PURCHASE_IN_FUTURE: the purchase is dated " + on + " and today is " + today);
        BigDecimal amount = r.amount().setScale(2, RoundingMode.HALF_EVEN);
        if (amount.signum() <= 0) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "PRICE_INVALID: the amount has to be more than zero");
        String key = r.idempotencyKey() == null || r.idempotencyKey().isBlank() ? null : r.idempotencyKey().trim();
        if (key != null) {
            // A second press of the same save is the same bill, not a second one.
            List<UUID> already = db.query("select id from office.supplies_purchases where tenant_id=? and idempotency_key=?",
                    (rs, n) -> (UUID) rs.getObject(1), tenant, key);
            if (!already.isEmpty()) return one(tenant, already.get(0));
        }
        UUID id = UUID.randomUUID();
        db.update("insert into office.supplies_purchases(id,tenant_id,vendor_id,vendor_name,purchased_on,amount,item,note,recorded_by,recorded_by_supplier,idempotency_key) "
                        + "values (?,?,?,?,?,?,?,?,?,?,?)",
                id, tenant, vendorId, vendorName, on, amount, blankToNull(r.item()), blankToNull(r.note()), actor, bySupplier, key);
        audit.record(actor, "SUPPLIES_PURCHASE_RECORDED", "supplies_purchase", id.toString(), "{\"amount\":\"" + amount.toPlainString() + "\"}");
        return one(tenant, id);
    }

    private PurchaseView one(UUID tenant, UUID id) {
        return db.query(SELECT + " where p.tenant_id=? and p.id=?", this::map, tenant, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "SUPPLIES_PURCHASE_NOT_FOUND"));
    }

    /** The supplier's name, and a refusal when it does not sell office stock: a restaurant's meals are not supplies. */
    private String suppliesVendorName(UUID tenant, UUID vendorId) {
        List<Object[]> row = db.query("select name, type from vendor.vendors where tenant_id=? and id=?",
                (rs, n) -> new Object[] {rs.getString(1), rs.getString(2)}, tenant, vendorId);
        if (row.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "VENDOR_NOT_FOUND");
        String type = (String) row.get(0)[1];
        if (!"SUPPLIES".equalsIgnoreCase(type == null ? "" : type))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "SUPPLIES_VENDOR_REQUIRED: this supplier does not sell office stock");
        return (String) row.get(0)[0];
    }

    /** The supplier this account manages, when it sells office stock. Read from the account, never from the request. */
    private UUID mySuppliesVendor(UUID userId) {
        UUID tenant = TenantContext.require();
        List<UUID> vendors = db.query("""
                select v.id from vendor.vendors v
                  join vendor.vendor_managers m on m.vendor_id = v.id and m.tenant_id = v.tenant_id
                  join company.employees e on e.id = m.employee_id and e.tenant_id = v.tenant_id
                 where v.tenant_id = ? and e.user_id = ? and e.active = true and v.type = 'SUPPLIES'
                 order by v.name
                """, (rs, n) -> (UUID) rs.getObject(1), tenant, userId);
        if (vendors.isEmpty())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "SUPPLIES_SUPPLIER_REQUIRED: this account does not manage a supplier of office stock");
        return vendors.get(0);
    }

    private PurchaseView map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new PurchaseView((UUID) rs.getObject("id"), (UUID) rs.getObject("vendor_id"), rs.getString("vendor_name"),
                rs.getObject("purchased_on", LocalDate.class), rs.getBigDecimal("amount"), rs.getString("item"), rs.getString("note"),
                rs.getBoolean("settled"), rs.getBoolean("recorded_by_supplier"), rs.getObject("created_at", OffsetDateTime.class));
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
