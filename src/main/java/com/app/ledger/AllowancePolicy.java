package com.app.ledger;

import com.app.shared.DomainException;
import com.app.shared.Money;
import java.util.UUID;

/** Company-funded limits. employeeId null = company default; an employee-specific policy overrides the default. Null amounts = no limit. */
public record AllowancePolicy(UUID employeeId, Money monthlyAmount, Money dailyAmount, Money perOrderCap) {
    public AllowancePolicy {
        for (Money m : new Money[] {monthlyAmount, dailyAmount, perOrderCap}) {
            if (m != null && m.isNegative()) throw new DomainException("Allowance amounts cannot be negative");
        }
    }
}
