package com.app.ledger.domain;

import static com.app.ledger.LedgerAccount.CASH_ON_HAND;
import static com.app.ledger.LedgerAccount.CATERING_EXPENSE;
import static com.app.ledger.LedgerAccount.COMPANY_SUBSIDY_EXPENSE;
import static com.app.ledger.LedgerAccount.EMPLOYEE_RECEIVABLE;
import static com.app.ledger.LedgerAccount.PAYMENT_CLEARING;
import static com.app.ledger.LedgerAccount.VENDOR_PAYABLE;

import com.app.costallocation.AllocationResult;
import com.app.costallocation.ParticipantAllocation;
import com.app.ledger.LedgerAccount;
import com.app.ledger.PaymentChannel;
import com.app.ledger.TransactionType;
import com.app.shared.DomainException;
import com.app.shared.Money;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The only place that decides which accounts a business event touches. Pure functions, easy to test. */
public final class Postings {

    private Postings() {}

    private record Leg(LedgerAccount account, UUID employeeId, UUID orderId, Money amount) {}

    /**
     * Per participant: receivable +pays, subsidy +company share, vendor payable -subtotal. Each participant's three legs
     * sum to zero (pays + subsidy = subtotal), so the whole transaction does too.
     */
    /**
     * A buffet reservation: the same shape as an order charge, but its own transaction type, so the ledger says
     * whether a pound was food or a buffet without anyone having to look the id up somewhere else.
     */
    public static LedgerTransaction buffetReservationCharge(UUID tenantId, UUID reservationId, AllocationResult a, boolean cash, UUID actorId, String key, Instant at) {
        List<Leg> legs = new ArrayList<>();
        for (ParticipantAllocation l : a.lines()) {
            if (cash) {
                // Paid at the buffet counter: the spending is on record and the same amount is booked as collected,
                // so nothing stays owed. The company owes the buffet the allowance only.
                legs.add(new Leg(EMPLOYEE_RECEIVABLE, l.participantId(), reservationId, l.employeePays()));
                legs.add(new Leg(EMPLOYEE_RECEIVABLE, l.participantId(), reservationId, l.employeePays().negate()));
                legs.add(new Leg(COMPANY_SUBSIDY_EXPENSE, l.participantId(), reservationId, l.companySubsidy()));
                legs.add(new Leg(VENDOR_PAYABLE, l.participantId(), reservationId, l.companySubsidy().negate()));
            } else {
                // Deferred, and cash-in-a-week, are the same books until the money arrives: the person owes their
                // share, the company carries the allowance, and the buffet is owed the whole bill. What separates
                // them is the due date and the collection, not the posting.
                legs.add(new Leg(EMPLOYEE_RECEIVABLE, l.participantId(), reservationId, l.employeePays()));
                legs.add(new Leg(COMPANY_SUBSIDY_EXPENSE, l.participantId(), reservationId, l.companySubsidy()));
                legs.add(new Leg(VENDOR_PAYABLE, l.participantId(), reservationId, l.subtotal().negate()));
            }
        }
        return build(tenantId, TransactionType.BUFFET_CHARGE, key, reservationId, actorId, null, at, legs,
                cash ? "Buffet reservation: paid in cash at the counter" : "Buffet reservation: charged to the person's account");
    }

    public static LedgerTransaction orderCharge(UUID tenantId, UUID orderId, AllocationResult a, boolean cash, UUID actorId, String key, Instant at) {
        List<Leg> legs = new ArrayList<>();
        for (ParticipantAllocation l : a.lines()) {
            if (cash) {
                // He paid the vendor at the counter: the money is recorded so his spending is visible, and the same
                // amount is booked as collected, so nothing stays owed. The company owes the vendor the allowance only.
                legs.add(new Leg(EMPLOYEE_RECEIVABLE, l.participantId(), orderId, l.employeePays()));
                legs.add(new Leg(EMPLOYEE_RECEIVABLE, l.participantId(), orderId, l.employeePays().negate()));
                legs.add(new Leg(COMPANY_SUBSIDY_EXPENSE, l.participantId(), orderId, l.companySubsidy()));
                legs.add(new Leg(VENDOR_PAYABLE, l.participantId(), orderId, l.companySubsidy().negate()));
            } else {
                legs.add(new Leg(EMPLOYEE_RECEIVABLE, l.participantId(), orderId, l.employeePays()));
                legs.add(new Leg(COMPANY_SUBSIDY_EXPENSE, l.participantId(), orderId, l.companySubsidy()));
                legs.add(new Leg(VENDOR_PAYABLE, l.participantId(), orderId, l.subtotal().negate()));
            }
        }
        return build(tenantId, TransactionType.ORDER_CHARGE, key, orderId, actorId, null, at, legs,
                cash ? "Order charge: paid in cash at the counter" : "Order charge: deferred to the company");
    }

    /**
     * A confirmed shared order. The company pays the restaurant in its settlement, exactly as it does for a single
     * order, so nobody is out of pocket and the organizer carries no "I paid the bill" debt: every member owes the
     * company the part their allowance did not cover, the company carries the allowance, and the bill is owed to the
     * restaurant. The legs balance to zero: the members' cash plus their allowances add up to the bill.
     */
    public static LedgerTransaction groupOrderCharge(UUID tenantId, UUID groupOrderId, UUID organizerId, Money total,
                                                     java.util.Map<UUID, Money> cashByMember,
                                                     java.util.Map<UUID, Money> allowanceByMember, boolean cash, UUID actorId,
                                                     String key, Instant at) {
        List<Leg> legs = new ArrayList<>();
        for (var e : cashByMember.entrySet()) {
            if (e.getValue() != null && e.getValue().isPositive()) legs.add(new Leg(EMPLOYEE_RECEIVABLE, e.getKey(), groupOrderId, e.getValue()));
        }
        for (var e : allowanceByMember.entrySet()) {
            if (e.getValue() != null && e.getValue().isPositive()) legs.add(new Leg(COMPANY_SUBSIDY_EXPENSE, e.getKey(), groupOrderId, e.getValue()));
        }
        Money allowances = Money.zero(total.currency());
        for (var e : allowanceByMember.entrySet()) {
            if (e.getValue() != null && e.getValue().isPositive()) allowances = allowances.plus(e.getValue());
        }
        if (total.isPositive()) {
            if (cash) {
                // Cash: the organizer paid the restaurant everything but the allowances, and the company pays those
                // itself, so the organizer is owed exactly what the members still owe him.
                Money paidByOrganizer = total.minus(allowances);
                if (paidByOrganizer.isPositive())
                    legs.add(new Leg(EMPLOYEE_RECEIVABLE, organizerId, groupOrderId, paidByOrganizer.negate()));
                if (allowances.isPositive())
                    legs.add(new Leg(VENDOR_PAYABLE, organizerId, groupOrderId, allowances.negate()));
            } else {
                // Deferred: the company pays the restaurant in its settlement; nobody is out of pocket.
                legs.add(new Leg(VENDOR_PAYABLE, organizerId, groupOrderId, total.negate()));
            }
        }
        return build(tenantId, TransactionType.ORDER_CHARGE, key, groupOrderId, actorId, null, at, legs,
                cash ? "Shared order: each member's share, and the bill the organizer paid"
                     : "Shared order: each member's share, and the bill the company owes the restaurant");
    }

    /**
     * A shared order the organizer paid for: each member's allowance is the company's expense, and the whole of it is
     * owed to the organizer, who is out of pocket until the company settles with them.
     */
    public static LedgerTransaction organizerReceivable(UUID tenantId, UUID groupOrderId, UUID organizerId,
                                                        java.util.Map<UUID, Money> allowanceByMember, UUID actorId,
                                                        String key, Instant at) {
        List<Leg> legs = new ArrayList<>();
        Money total = Money.zero(Money.EGP);
        for (var e : allowanceByMember.entrySet()) {
            if (!e.getValue().isPositive()) continue;
            legs.add(new Leg(COMPANY_SUBSIDY_EXPENSE, e.getKey(), groupOrderId, e.getValue()));
            total = total.plus(e.getValue());
        }
        if (legs.isEmpty()) return build(tenantId, TransactionType.ORDER_CHARGE, key, groupOrderId, actorId, null, at,
                List.of(), "Shared order: no allowance used");
        legs.add(new Leg(EMPLOYEE_RECEIVABLE, organizerId, groupOrderId, total.negate()));
        return build(tenantId, TransactionType.ORDER_CHARGE, key, groupOrderId, actorId, null, at, legs,
                "Shared order: allowance owed to the organizer");
    }

    /** Buffet reservation charge: employee receivable increases and the vendor payable is credited. */
    public static LedgerTransaction buffetCharge(UUID tenantId, UUID employeeId, UUID sessionId, Money amount,
                                                 UUID actorId, String key, Instant at) {
        requirePositive(amount);
        List<Leg> legs = List.of(
                new Leg(EMPLOYEE_RECEIVABLE, employeeId, sessionId, amount),
                new Leg(VENDOR_PAYABLE, null, sessionId, amount.negate()));
        return build(tenantId, TransactionType.BUFFET_CHARGE, key, sessionId, actorId, null, at, legs, "Buffet reservation charge");
    }

    /** Cash goes to the collector, online goes to clearing; either way the employee's receivable shrinks. */
    public static LedgerTransaction payment(UUID tenantId, UUID employeeId, UUID orderId, Money amount, PaymentChannel channel,
                                            UUID collectorEmployeeId, UUID actorId, String key, Instant at) {
        requirePositive(amount);
        List<Leg> legs = new ArrayList<>();
        legs.add(new Leg(EMPLOYEE_RECEIVABLE, employeeId, orderId, amount.negate()));
        if (channel == PaymentChannel.CASH) {
            if (collectorEmployeeId == null) throw new DomainException("A cash collection needs a collector");
            legs.add(new Leg(CASH_ON_HAND, collectorEmployeeId, orderId, amount));
            return build(tenantId, TransactionType.CASH_COLLECTION, key, orderId, actorId, null, at, legs, "Cash collected");
        }
        legs.add(new Leg(PAYMENT_CLEARING, null, orderId, amount));
        return build(tenantId, TransactionType.EMPLOYEE_PAYMENT, key, orderId, actorId, null, at, legs, "Online payment");
    }

    /** The vendor payable (a credit) is cleared by paying out of cash on hand or clearing. */
    public static LedgerTransaction vendorSettlement(UUID tenantId, UUID orderId, Money amount, LedgerAccount source,
                                                     UUID holderEmployeeId, UUID actorId, String key, Instant at) {
        requirePositive(amount);
        requirePayoutSource(source);
        List<Leg> legs = List.of(
                new Leg(VENDOR_PAYABLE, null, orderId, amount),
                new Leg(source, source == CASH_ON_HAND ? holderEmployeeId : null, orderId, amount.negate()));
        return build(tenantId, TransactionType.VENDOR_SETTLEMENT, key, orderId, actorId, null, at, legs, "Vendor settlement");
    }

    /**
     * A catering event the company received: the cost is the company's, and it owes that restaurant the same amount until
     * finance pays it. No employee is involved, so no leg touches a wallet.
     */
    public static LedgerTransaction cateringExpense(UUID tenantId, UUID eventId, Money amount, UUID actorId, String key, Instant at) {
        requirePositive(amount);
        List<Leg> legs = List.of(
                new Leg(CATERING_EXPENSE, null, eventId, amount),
                new Leg(VENDOR_PAYABLE, null, eventId, amount.negate()));
        return build(tenantId, TransactionType.CATERING_EXPENSE, key, eventId, actorId, null, at, legs, "Catering event");
    }

    /** Pays money back to an employee whose receivable is negative (a credit). */
    public static LedgerTransaction refundPayout(UUID tenantId, UUID employeeId, UUID orderId, Money amount, LedgerAccount source,
                                                 UUID holderEmployeeId, UUID actorId, String key, Instant at) {
        requirePositive(amount);
        requirePayoutSource(source);
        List<Leg> legs = List.of(
                new Leg(EMPLOYEE_RECEIVABLE, employeeId, orderId, amount),
                new Leg(source, source == CASH_ON_HAND ? holderEmployeeId : null, orderId, amount.negate()));
        return build(tenantId, TransactionType.REFUND, key, orderId, actorId, null, at, legs, "Refund paid out");
    }

    /** The exact opposite of an existing transaction, linked to it. Used for cancellations and corrections. */
    public static LedgerTransaction reversal(LedgerTransaction original, TransactionType reason, UUID actorId, String key, Instant at) {
        if (reason != TransactionType.CANCELLATION_ADJUSTMENT && reason != TransactionType.CORRECTION) {
            throw new DomainException("A reversal must be a CANCELLATION_ADJUSTMENT or a CORRECTION");
        }
        List<Leg> legs = original.entries().stream()
                .map(e -> new Leg(e.account(), e.employeeId(), e.orderId(), e.amount().negate()))
                .toList();
        return build(original.tenantId(), reason, key, original.orderId(), actorId, original.id(), at, legs,
                "Reversal of " + original.id());
    }

    private static LedgerTransaction build(UUID tenantId, TransactionType type, String key, UUID orderId, UUID actorId,
                                           UUID reverses, Instant at, List<Leg> legs, String memo) {
        UUID txId = UUID.randomUUID();
        List<LedgerEntry> entries = legs.stream()
                .map(l -> new LedgerEntry(UUID.randomUUID(), tenantId, txId, type, l.account(), l.employeeId(), l.orderId(), l.amount(), memo, at))
                .toList();
        return new LedgerTransaction(txId, tenantId, type, key, orderId, actorId, reverses, at, entries);
    }

    private static void requirePositive(Money amount) {
        if (!amount.isPositive()) throw new DomainException("Amount must be positive");
    }

    private static void requirePayoutSource(LedgerAccount source) {
        if (source != CASH_ON_HAND && source != PAYMENT_CLEARING) throw new DomainException("Payouts come from cash on hand or payment clearing");
    }
}
