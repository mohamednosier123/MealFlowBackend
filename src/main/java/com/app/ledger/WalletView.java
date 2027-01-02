package com.app.ledger;

import com.app.shared.Money;

/**
 * outstanding = totalSpending - amountPaid. A negative outstanding means the employee has a credit (refund due).
 *
 * <p>The breakdown is what makes one number readable: a wallet of 1616 is 327 of food orders plus 1289 of buffet
 * reservations. {@code ordersLedgerTotal} is what was spent on orders, cash and deferred alike; {@code ordersPaidCash} is
 * what has been paid against it. Both are read from the same ledger entries as {@code ordersOwed}, so
 * {@code ordersOwed = ordersLedgerTotal - ordersPaidCash} always holds.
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
        Money ordersPaidCash,
        /** Money that is on the account but belongs to no order, the buffet or a shared order. */
        Money otherOwed,
        /**
         * What the office boy is owed: the company tab he carries plus his own credit. It is a separate ledger, so it is
         * its own component, and the components add up to {@code outstanding} - one number, one name, everywhere.
         */
        Money officeOwed) {}
