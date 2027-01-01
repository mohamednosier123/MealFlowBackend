package com.app.ledger;

import com.app.shared.Money;

/**
 * outstanding = totalSpending - amountPaid. A negative outstanding means the employee has a credit (refund due).
 *
 * <p>The breakdown is what makes one number readable: a wallet of 1616 is 327 of food orders plus 1289 of buffet
 * reservations. {@code ordersLedgerTotal} is every order the employee placed, cash and deferred alike, because it is
 * their record; {@code ordersPaidCash} is the part they paid at the counter, so the money still on their account is
 * {@code ordersOwed = ordersLedgerTotal - ordersPaidCash}.
 */
public record WalletView(
        Money totalSpending,
        Money amountPaid,
        Money outstanding,
        Money companyContributions,
        Money monthlyAllowance,
        Money remainingMonthlyAllowance,
        Money remainingDailyAllowance,
        Money ordersOwed,
        Money buffetOwed,
        Money groupOwed,
        /** What was paid and refunded outside any one order: it reduces the total and belongs to no bucket. */
        Money settled,
        Money ordersLedgerTotal,
        Money ordersPaidCash) {}
