package com.app.ledger.domain;

import static com.app.ledger.LedgerAccount.COMPANY_SUBSIDY_EXPENSE;

import com.app.ledger.AllowancePolicy;
import com.app.ledger.RemainingAllowance;
import com.app.shared.Money;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.List;

/** Remaining company-funded amount = allowance minus the net subsidy already booked in the same day / month (local time). */
public final class AllowanceCalculator {

    private AllowanceCalculator() {}

    public static RemainingAllowance remaining(AllowancePolicy policy, List<LedgerEntry> employeeEntries, ZonedDateTime at) {
        if (policy == null) return RemainingAllowance.unlimited();
        var zone = at.getZone();
        YearMonth month = YearMonth.from(at);
        var day = at.toLocalDate();
        Money usedMonth = null, usedDay = null;
        for (LedgerEntry e : employeeEntries) {
            if (e.account() != COMPANY_SUBSIDY_EXPENSE || e.createdAt().isAfter(at.toInstant())) continue;
            ZonedDateTime when = e.createdAt().atZone(zone);
            if (usedMonth == null) { usedMonth = Money.zero(e.amount().currency()); usedDay = usedMonth; }
            if (YearMonth.from(when).equals(month)) usedMonth = usedMonth.plus(e.amount());
            if (when.toLocalDate().equals(day)) usedDay = usedDay.plus(e.amount());
        }
        return new RemainingAllowance(
                left(policy.dailyAmount(), usedDay),
                left(policy.monthlyAmount(), usedMonth),
                policy.perOrderCap());
    }

    private static Money left(Money allowance, Money used) {
        if (allowance == null) return null;
        Money remaining = used == null ? allowance : allowance.minus(used);
        return remaining.isNegative() ? Money.zero(allowance.currency()) : remaining;
    }
}
