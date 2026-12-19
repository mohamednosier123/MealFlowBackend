package com.app.pricing;

import com.app.shared.Money;

/**
 * Remaining company-funded amounts for this employee (computed by the ledger from the allowance and past subsidies).
 * Null means "no limit of that kind". They limit what the COMPANY pays, never what the employee may order.
 */
public record EmployeeLimits(Money perOrderSubsidyCap, Money dailySubsidyRemaining, Money monthlySubsidyRemaining) {
    public static EmployeeLimits none() { return new EmployeeLimits(null, null, null); }
}
