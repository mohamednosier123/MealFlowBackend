package com.app.ledger;

import com.app.shared.Money;

/** What the company may still contribute for this employee. Null = unlimited. Feeds pricing's EmployeeLimits. */
public record RemainingAllowance(Money daily, Money monthly, Money perOrderCap) {
    public static RemainingAllowance unlimited() { return new RemainingAllowance(null, null, null); }
}
