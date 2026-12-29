package com.app.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Public contract for settling a supplier on something that is not a delivered order, such as a gift campaign. The money rules are the
 * same as everywhere: the gross is what the company owes, the commission is the platform's margin, and the net is what the supplier
 * is paid. The settlement starts as a draft, so the finance team approves and pays it from the usual settlement screen.
 */
public interface VendorSettlementApi {

    /**
     * Records one supplier payout as a draft settlement and returns its id. Safe to repeat for the same source: the second call
     * returns the settlement that already exists instead of paying the supplier twice.
     */
    UUID recordSupplierPayout(UUID tenantId, UUID vendorId, String vendorName, LocalDate serviceDate, BigDecimal gross, BigDecimal commissionRate,
                              String sourceType, UUID sourceId, UUID actorId);

    /** Voids the draft settlement behind a source that was cancelled, freeing it for a later settlement. Returns false when there was nothing to void. */
    boolean voidSupplierPayout(UUID tenantId, UUID settlementId, String reason, UUID actorId);
}
