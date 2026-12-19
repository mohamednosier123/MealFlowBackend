package com.app.ledger;

import com.app.shared.Money;

/** outstanding = totalSpending - amountPaid. A negative outstanding means the employee has a credit (refund due). */
public record WalletView(
        Money totalSpending,
        Money amountPaid,
        Money outstanding,
        Money companyContributions,
        Money monthlyAllowance,
        Money remainingMonthlyAllowance,
        Money remainingDailyAllowance) {}
