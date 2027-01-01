package com.app.payment;

import com.app.audit.AuditService;
import com.app.shared.DomainException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Supplier payouts for sources other than a delivered order (today: a gift campaign). It writes the same two tables the settlement
 * screen works on, so finance approves and pays it there and the ledger posting is the one already tested.
 */
@Service
@Transactional
class SupplierSettlementService implements VendorSettlementApi {

    /** Only sources this module knows how to price per unit. An order is settled from its own lines, never through here. */
    private static final Set<String> ALLOWED = Set.of("GIFT");

    private final JdbcTemplate db;
    private final AuditService audit;

    SupplierSettlementService(JdbcTemplate db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    @Override
    public UUID recordSupplierPayout(UUID tenantId, UUID vendorId, String vendorName, LocalDate serviceDate, BigDecimal gross, BigDecimal commissionRate,
                                     String sourceType, UUID sourceId, UUID actorId) {
        if (sourceType == null || !ALLOWED.contains(sourceType)) throw new DomainException("SETTLEMENT_SOURCE_INVALID: " + sourceType);
        if (vendorId == null || vendorName == null || vendorName.isBlank()) throw new DomainException("SETTLEMENT_SUPPLIER_REQUIRED");
        if (serviceDate == null) throw new DomainException("SETTLEMENT_DATE_REQUIRED");
        BigDecimal amount = money(gross);
        if (amount.signum() <= 0) throw new DomainException("SETTLEMENT_AMOUNT_INVALID: the supplier total must be more than zero");
        BigDecimal rate = commissionRate == null ? BigDecimal.ZERO : commissionRate;
        if (rate.signum() < 0 || rate.compareTo(new BigDecimal("0.5")) > 0) throw new DomainException("SETTLEMENT_COMMISSION_INVALID");

        List<UUID> already = db.query("select settlement_id from vendor_settlement_orders where source_type=? and source_id=?",
                (rs, n) -> (UUID) rs.getObject(1), sourceType, sourceId);
        if (!already.isEmpty()) return already.get(0);

        BigDecimal commission = amount.multiply(rate).setScale(2, RoundingMode.HALF_EVEN);
        UUID id = UUID.randomUUID();
        // The kind is the source's own: a gift campaign is settled as GIFTS, never under the restaurant's meals.
        db.update("insert into vendor_settlements(id,tenant_id,vendor_id,vendor_name,period_start,period_end,gross_amount,commission_rate,commission_amount,net_amount,order_count,status,created_by,kind) "
                        + "values (?,?,?,?,?,?,?,?,?,?,1,'DRAFT',?,?)",
                id, tenantId, vendorId, vendorName.trim(), serviceDate, serviceDate, amount, rate, commission, amount.subtract(commission), actorId,
                SettlementKind.ofSource(sourceType).name());
        db.update("insert into vendor_settlement_orders(settlement_id,source_type,source_id,amount) values (?,?,?,?)", id, sourceType, sourceId, amount);
        audit.record(actorId, "SUPPLIER_SETTLEMENT_DRAFTED", "vendor_settlement", id.toString(),
                "{\"source\":\"" + sourceType + "\",\"net\":\"" + amount.subtract(commission).toPlainString() + "\"}");
        return id;
    }

    @Override
    public boolean voidSupplierPayout(UUID tenantId, UUID settlementId, String reason, UUID actorId) {
        if (settlementId == null) return false;
        int n = db.update("update vendor_settlements set status='VOID', void_reason=?, voided_by=?, voided_at=now() where tenant_id=? and id=? and status in ('DRAFT','APPROVED')",
                reason == null || reason.isBlank() ? "Source cancelled" : reason.trim(), actorId, tenantId, settlementId);
        if (n == 0) return false;
        db.update("delete from vendor_settlement_orders where settlement_id=?", settlementId);   // frees the source for a new settlement
        audit.record(actorId, "SUPPLIER_SETTLEMENT_VOIDED", "vendor_settlement", settlementId.toString(), null);
        return true;
    }

    private static BigDecimal money(BigDecimal v) { return v == null ? BigDecimal.ZERO.setScale(2) : v.setScale(2, RoundingMode.HALF_EVEN); }
}
