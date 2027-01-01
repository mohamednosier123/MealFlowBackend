package com.app.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.app.costallocation.AllocationRequest;
import com.app.costallocation.AllocationResult;
import com.app.costallocation.AllocationRule;
import com.app.costallocation.Participant;
import com.app.costallocation.SharedAmount;
import com.app.costallocation.domain.AllocationEngine;
import com.app.ledger.domain.AllowanceCalculator;
import com.app.ledger.domain.LedgerEntry;
import com.app.ledger.domain.LedgerTransaction;
import com.app.ledger.domain.Postings;
import com.app.ledger.domain.WalletCalculator;
import com.app.shared.DomainException;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LedgerDomainTests {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");
    private static final Instant NOW = ZonedDateTime.of(2026, 11, 18, 9, 0, 0, 0, CAIRO).toInstant();

    private static Money egp(String v) { return Money.egp(v); }

    private static String key() { return UUID.randomUUID().toString(); }

    /** The five-employee breakfast: items 80..120, delivery 50, company subsidy 100. */
    private static AllocationResult breakfast(UUID[] ids) {
        String[] items = {"80", "90", "100", "110", "120"};
        List<Participant> ps = new ArrayList<>();
        for (int i = 0; i < 5; i++) ps.add(new Participant(ids[i], egp(items[i]), 1));
        return new AllocationEngine().allocate(new AllocationRequest(Money.EGP, ps, null,
                SharedAmount.of(egp("50"), AllocationRule.EQUAL), null, SharedAmount.of(egp("100"), AllocationRule.PROPORTIONAL_TO_VALUE)));
    }

    private static UUID[] fiveIds() {
        UUID[] ids = new UUID[5];
        for (int i = 0; i < 5; i++) ids[i] = UUID.randomUUID();
        return ids;
    }

    private static List<LedgerEntry> about(UUID employee, List<LedgerTransaction> txs) {
        List<LedgerEntry> out = new ArrayList<>();
        for (LedgerTransaction t : txs) for (LedgerEntry e : t.entries()) if (employee.equals(e.employeeId())) out.add(e);
        return out;
    }

    private static Money sumOn(LedgerAccount account, List<LedgerTransaction> txs) {
        Money total = Money.zero(Money.EGP);
        for (LedgerTransaction t : txs) for (LedgerEntry e : t.entries()) if (e.account() == account) total = total.plus(e.amount());
        return total;
    }

    @Test
    void orderChargeIsBalancedAndMatchesTheAllocation() {
        UUID[] ids = fiveIds();
        UUID order = UUID.randomUUID();
        LedgerTransaction tx = Postings.orderCharge(TENANT, order, breakfast(ids), false, ACTOR, key(), NOW);

        Money sum = Money.zero(Money.EGP);
        for (LedgerEntry e : tx.entries()) sum = sum.plus(e.amount());
        assertEquals(egp("0"), sum);
        assertEquals(egp("450"), sumOn(LedgerAccount.EMPLOYEE_RECEIVABLE, List.of(tx)));
        assertEquals(egp("100"), sumOn(LedgerAccount.COMPANY_SUBSIDY_EXPENSE, List.of(tx)));
        assertEquals(egp("-550"), sumOn(LedgerAccount.VENDOR_PAYABLE, List.of(tx)));

        WalletCalculator.Wallet first = WalletCalculator.compute(about(ids[0], List.of(tx)), Money.EGP);
        assertEquals(egp("74"), first.totalSpending());
        assertEquals(egp("74"), first.outstanding());
        assertEquals(egp("16"), first.companyContributions());
        assertEquals(egp("0"), first.amountPaid());
    }

    @Test
    void buffetReservationIsChargedToEmployeeWithoutApplyingSubsidy() {
        UUID employee = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        LedgerTransaction tx = Postings.buffetCharge(TENANT, employee, session, egp("125.50"), ACTOR, key(), NOW);
        assertEquals(TransactionType.BUFFET_CHARGE, tx.type());
        assertEquals(egp("0"), sumOn(LedgerAccount.EMPLOYEE_RECEIVABLE, List.of(tx)).plus(
                sumOn(LedgerAccount.VENDOR_PAYABLE, List.of(tx))));
        assertEquals(egp("125.50"), sumOn(LedgerAccount.EMPLOYEE_RECEIVABLE, List.of(tx)));
        assertEquals(egp("-125.50"), sumOn(LedgerAccount.VENDOR_PAYABLE, List.of(tx)));
        assertEquals(egp("0"), sumOn(LedgerAccount.COMPANY_SUBSIDY_EXPENSE, List.of(tx)));
        WalletCalculator.Wallet wallet = WalletCalculator.compute(about(employee,List.of(tx)),Money.EGP);
        assertEquals(egp("125.50"),wallet.totalSpending());
        assertEquals(egp("125.50"),wallet.outstanding());
        assertEquals(egp("0"),wallet.companyContributions());
    }

    @Test
    void anUnbalancedTransactionCannotBeCreated() {
        UUID txId = UUID.randomUUID();
        LedgerEntry only = new LedgerEntry(UUID.randomUUID(), TENANT, txId, TransactionType.CORRECTION,
                LedgerAccount.EMPLOYEE_RECEIVABLE, UUID.randomUUID(), null, egp("5"), "x", NOW);
        assertThrows(DomainException.class, () -> new LedgerTransaction(txId, TENANT, TransactionType.CORRECTION, "k", null, ACTOR, null, NOW, List.of(only)));
    }

    @Test
    void cashCollectionMovesMoneyFromTheEmployeeToTheCollector() {
        UUID[] ids = fiveIds();
        UUID organizer = ids[4];
        LedgerTransaction charge = Postings.orderCharge(TENANT, UUID.randomUUID(), breakfast(ids), false, ACTOR, key(), NOW);
        LedgerTransaction cash = Postings.payment(TENANT, ids[0], charge.orderId(), egp("50"), PaymentChannel.CASH, organizer, ACTOR, key(), NOW);

        assertEquals(TransactionType.CASH_COLLECTION, cash.type());
        WalletCalculator.Wallet w = WalletCalculator.compute(about(ids[0], List.of(charge, cash)), Money.EGP);
        assertEquals(egp("50"), w.amountPaid());
        assertEquals(egp("24"), w.outstanding());
        assertEquals(egp("50"), sumOn(LedgerAccount.CASH_ON_HAND, List.of(cash)));
    }

    @Test
    void settlingTheVendorClearsThePayable() {
        UUID[] ids = fiveIds();
        LedgerTransaction charge = Postings.orderCharge(TENANT, UUID.randomUUID(), breakfast(ids), false, ACTOR, key(), NOW);
        LedgerTransaction cash = Postings.payment(TENANT, ids[0], charge.orderId(), egp("74"), PaymentChannel.CASH, ids[4], ACTOR, key(), NOW);
        LedgerTransaction settle = Postings.vendorSettlement(TENANT, charge.orderId(), egp("550"), LedgerAccount.CASH_ON_HAND, ids[4], ACTOR, key(), NOW);
        assertEquals(egp("0"), sumOn(LedgerAccount.VENDOR_PAYABLE, List.of(charge, settle)));
        assertEquals(egp("-476"), sumOn(LedgerAccount.CASH_ON_HAND, List.of(cash, settle))); // organizer fronted the rest
    }

    @Test
    void cancellationReversesEverythingExactlyAndALaterRefundZeroesTheEmployee() {
        UUID[] ids = fiveIds();
        LedgerTransaction charge = Postings.orderCharge(TENANT, UUID.randomUUID(), breakfast(ids), false, ACTOR, key(), NOW);
        LedgerTransaction cash = Postings.payment(TENANT, ids[0], charge.orderId(), egp("74"), PaymentChannel.CASH, ids[4], ACTOR, key(), NOW);
        LedgerTransaction cancel = Postings.reversal(charge, TransactionType.CANCELLATION_ADJUSTMENT, ACTOR, key(), NOW);

        assertEquals(charge.id(), cancel.reversesTransactionId());
        WalletCalculator.Wallet afterCancel = WalletCalculator.compute(about(ids[0], List.of(charge, cash, cancel)), Money.EGP);
        assertEquals(egp("0"), afterCancel.totalSpending());
        assertEquals(egp("-74"), afterCancel.outstanding()); // credit: the company owes the employee

        LedgerTransaction payout = Postings.refundPayout(TENANT, ids[0], charge.orderId(), egp("74"), LedgerAccount.CASH_ON_HAND, ids[4], ACTOR, key(), NOW);
        WalletCalculator.Wallet settled = WalletCalculator.compute(about(ids[0], List.of(charge, cash, cancel, payout)), Money.EGP);
        assertEquals(egp("0"), settled.outstanding());
        assertEquals(egp("0"), settled.amountPaid());
        assertEquals(egp("0"), settled.companyContributions());
        assertEquals(egp("0"), sumOn(LedgerAccount.VENDOR_PAYABLE, List.of(charge, cancel)));
    }

    @Test
    void onlyReversalReasonsAreAccepted() {
        UUID[] ids = fiveIds();
        LedgerTransaction charge = Postings.orderCharge(TENANT, UUID.randomUUID(), breakfast(ids), false, ACTOR, key(), NOW);
        assertThrows(DomainException.class, () -> Postings.reversal(charge, TransactionType.REFUND, ACTOR, key(), NOW));
    }

    @Test
    void monthlyAndDailyAllowanceUsageCountsOnlyTheMatchingPeriod() {
        UUID employee = UUID.randomUUID();
        UUID[] ids = {employee, UUID.randomUUID()};
        AllocationResult small = new AllocationEngine().allocate(new AllocationRequest(Money.EGP,
                List.of(new Participant(ids[0], egp("100"), 1), new Participant(ids[1], egp("100"), 1)), null, null, null,
                SharedAmount.of(egp("40"), AllocationRule.EQUAL))); // 20 each

        Instant lastMonth = ZonedDateTime.of(2026, 10, 20, 9, 0, 0, 0, CAIRO).toInstant();
        Instant earlierThisMonth = ZonedDateTime.of(2026, 11, 2, 9, 0, 0, 0, CAIRO).toInstant();
        List<LedgerTransaction> txs = List.of(
                Postings.orderCharge(TENANT, UUID.randomUUID(), small, false, ACTOR, key(), lastMonth),
                Postings.orderCharge(TENANT, UUID.randomUUID(), small, false, ACTOR, key(), earlierThisMonth),
                Postings.orderCharge(TENANT, UUID.randomUUID(), small, false, ACTOR, key(), NOW));

        AllowancePolicy policy = new AllowancePolicy(null, egp("100"), egp("30"), egp("25"));
        RemainingAllowance r = AllowanceCalculator.remaining(policy, about(employee, txs), ZonedDateTime.ofInstant(NOW, CAIRO));
        assertEquals(egp("60"), r.monthly());   // 100 - (20 earlier this month + 20 today); last month ignored
        assertEquals(egp("10"), r.daily());     // 30 - 20 today
        assertEquals(egp("25"), r.perOrderCap());
    }

    @Test
    void allowanceNeverGoesBelowZeroAndNoPolicyMeansUnlimited() {
        UUID employee = UUID.randomUUID();
        AllocationResult big = new AllocationEngine().allocate(new AllocationRequest(Money.EGP,
                List.of(new Participant(employee, egp("500"), 1)), null, null, null, SharedAmount.of(egp("200"), AllocationRule.EQUAL)));
        LedgerTransaction tx = Postings.orderCharge(TENANT, UUID.randomUUID(), big, false, ACTOR, key(), NOW);
        ZonedDateTime at = ZonedDateTime.ofInstant(NOW, CAIRO);
        assertEquals(egp("0"), AllowanceCalculator.remaining(new AllowancePolicy(null, egp("100"), null, null), about(employee, List.of(tx)), at).monthly());
        assertEquals(null, AllowanceCalculator.remaining(null, about(employee, List.of(tx)), at).monthly());
    }

    @Test
    void aCancelledOrderGivesTheAllowanceBack() {
        UUID employee = UUID.randomUUID();
        AllocationResult one = new AllocationEngine().allocate(new AllocationRequest(Money.EGP,
                List.of(new Participant(employee, egp("100"), 1)), null, null, null, SharedAmount.of(egp("30"), AllocationRule.EQUAL)));
        LedgerTransaction charge = Postings.orderCharge(TENANT, UUID.randomUUID(), one, false, ACTOR, key(), NOW);
        LedgerTransaction cancel = Postings.reversal(charge, TransactionType.CANCELLATION_ADJUSTMENT, ACTOR, key(), NOW);
        RemainingAllowance r = AllowanceCalculator.remaining(new AllowancePolicy(null, egp("100"), null, null),
                about(employee, List.of(charge, cancel)), ZonedDateTime.ofInstant(NOW, CAIRO));
        assertEquals(egp("100"), r.monthly());
    }

    /** Whatever happens, per transaction the entries sum to zero and outstanding = spending - paid. */
    @Test
    void randomSequencesOfEventsKeepEveryInvariant() {
        Random random = new Random(11);
        for (int run = 0; run < 400; run++) {
            UUID[] ids = fiveIds();
            List<LedgerTransaction> txs = new ArrayList<>();
            List<LedgerTransaction> charges = new ArrayList<>();
            List<LedgerTransaction> reversed = new ArrayList<>();
            for (int step = 0; step < 12; step++) {
                int action = random.nextInt(4);
                if (action == 0 || charges.isEmpty()) {
                    LedgerTransaction c = Postings.orderCharge(TENANT, UUID.randomUUID(), randomOrder(ids, random), false, ACTOR, key(), NOW);
                    charges.add(c);
                    txs.add(c);
                } else if (action == 1) {
                    Money amount = Money.of(BigDecimal.valueOf(1 + random.nextInt(9_000), 2), Money.EGP);
                    txs.add(Postings.payment(TENANT, ids[random.nextInt(5)], null, amount,
                            random.nextBoolean() ? PaymentChannel.CASH : PaymentChannel.ONLINE, ids[0], ACTOR, key(), NOW));
                } else if (action == 2) {
                    LedgerTransaction target = charges.get(random.nextInt(charges.size()));
                    if (!reversed.contains(target)) {
                        reversed.add(target);
                        txs.add(Postings.reversal(target, TransactionType.CANCELLATION_ADJUSTMENT, ACTOR, key(), NOW));
                    }
                } else {
                    Money amount = Money.of(BigDecimal.valueOf(1 + random.nextInt(5_000), 2), Money.EGP);
                    txs.add(Postings.refundPayout(TENANT, ids[random.nextInt(5)], null, amount, LedgerAccount.CASH_ON_HAND, ids[0], ACTOR, key(), NOW));
                }
            }
            Money everything = Money.zero(Money.EGP);
            for (LedgerTransaction t : txs) for (LedgerEntry e : t.entries()) everything = everything.plus(e.amount());
            assertEquals(egp("0"), everything);
            for (UUID id : ids) {
                WalletCalculator.Wallet w = WalletCalculator.compute(about(id, txs), Money.EGP);
                assertEquals(w.totalSpending().minus(w.amountPaid()), w.outstanding());
            }
        }
    }

    private static AllocationResult randomOrder(UUID[] ids, Random random) {
        List<Participant> ps = new ArrayList<>();
        Money items = Money.zero(Money.EGP);
        for (UUID id : ids) {
            Money m = Money.of(BigDecimal.valueOf(1 + random.nextInt(30_000), 2), Money.EGP);
            items = items.plus(m);
            ps.add(new Participant(id, m, 1));
        }
        Money delivery = Money.of(BigDecimal.valueOf(random.nextInt(6_000), 2), Money.EGP);
        Money subsidy = items.plus(delivery).times(new BigDecimal("0.2"));
        return new AllocationEngine().allocate(new AllocationRequest(Money.EGP, ps, null,
                SharedAmount.of(delivery, AllocationRule.EQUAL), null, SharedAmount.of(subsidy, AllocationRule.PROPORTIONAL_TO_VALUE)));
    }
}
