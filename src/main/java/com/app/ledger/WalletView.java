package com.app.ledger;

import com.app.shared.Money;

/**
 * outstanding = totalSpending - amountPaid. A negative outstanding means the employee has a credit (refund due).
 *
 * <p>The breakdown is what makes one number readable: a wallet of 1616 is 327 of food orders plus 1289 of buffet
 * reservations, and {@code ordersLedgerTotal} is the figure the orders screen shows, so any gap can be explained
 * instead of guessed at.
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
        Money ordersLedgerTotal) {}
