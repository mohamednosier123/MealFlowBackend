package com.app.ledger;

import com.app.costallocation.AllocationResult;
import com.app.shared.Money;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Public contract of the ledger. Every posting needs an idempotency key: repeating a request with the same key
 * returns the original transaction and writes nothing. Participant ids in allocations are employee ids.
 */
public interface LedgerApi {
    PostedTransaction postOrderCharge(UUID tenantId, UUID orderId, AllocationResult allocation, boolean cash, UUID actorId, String idempotencyKey);

    /**
     * A confirmed shared order: the members' allowances are the company's expense and the company owes that total to the
     * organizer, who paid the vendor. Recorded as a negative receivable on the organizer, so it shows as money owed to them.
     */
    PostedTransaction postOrganizerReceivable(UUID tenantId, UUID groupOrderId, UUID organizerId,
                                              java.util.Map<UUID, com.app.shared.Money> allowanceByMember, UUID actorId,
                                              String idempotencyKey);

    /** A confirmed shared order: every member's cash share on their wallet, and the bill credited to the organizer who paid it. */
    PostedTransaction postGroupOrderCharge(UUID tenantId, UUID groupOrderId, UUID organizerId, Money total,
                                           java.util.Map<UUID, Money> cashByMember, java.util.Map<UUID, Money> allowanceByMember,
                                           boolean cash, UUID actorId, String idempotencyKey);

    /** Charges an employee for a buffet reservation without applying a meal subsidy. */
    PostedTransaction postBuffetReservationCharge(UUID tenantId, UUID reservationId, AllocationResult allocation, boolean cash, UUID actorId, String idempotencyKey);
    PostedTransaction postBuffetCharge(UUID tenantId, UUID employeeId, UUID buffetSessionId, Money amount, UUID actorId, String idempotencyKey);

    /** An employee settles part of what they owe, in cash to a collector or online. */
    PostedTransaction postPayment(UUID tenantId, UUID employeeId, UUID orderId, Money amount, PaymentChannel channel,
                                  UUID collectorEmployeeId, UUID actorId, String idempotencyKey);

    /** Money leaves the collector's cash (or online clearing) to pay the vendor. */
    PostedTransaction postVendorSettlement(UUID tenantId, UUID orderId, Money amount, LedgerAccount source,
                                           UUID holderEmployeeId, UUID actorId, String idempotencyKey);

    /** A received catering event: the company's cost, and what it owes that restaurant until it is paid. */
    PostedTransaction postCateringExpense(UUID tenantId, UUID eventId, Money amount, UUID actorId, String idempotencyKey);

    /** Pays money back to an employee who has a credit balance. */
    PostedTransaction postRefundPayout(UUID tenantId, UUID employeeId, UUID orderId, Money amount, LedgerAccount source,
                                       UUID holderEmployeeId, UUID actorId, String idempotencyKey);

    /** Exact reversing transaction (reason: CANCELLATION_ADJUSTMENT or CORRECTION). A transaction can be reversed only once. */
    PostedTransaction reverse(UUID tenantId, UUID transactionId, TransactionType reason, UUID actorId, String idempotencyKey);

    WalletView wallet(UUID tenantId, UUID employeeId, ZonedDateTime at);

    /**
     * What each person still owes for the period, split by the thing they owe it for. This is the one place the split is
     * computed: the wallet asks it for one person and the unified report asks it for everyone, so the two agree by
     * construction instead of each counting from its own table.
     */
    java.util.Map<UUID, OwedBreakdown> owedByEmployee(UUID tenantId, java.time.Instant from, java.time.Instant to);

    List<LedgerEntryView> history(UUID tenantId, UUID employeeId, int page, int size);

    RemainingAllowance remainingAllowance(UUID tenantId, UUID employeeId, ZonedDateTime at);

    AllowancePolicy setAllowance(UUID tenantId, AllowancePolicy policy);

    Optional<AllowancePolicy> companyAllowance(UUID tenantId);
}
