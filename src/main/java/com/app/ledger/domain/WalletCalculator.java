package com.app.ledger.domain;

import static com.app.ledger.LedgerAccount.COMPANY_SUBSIDY_EXPENSE;
import static com.app.ledger.LedgerAccount.EMPLOYEE_RECEIVABLE;

import com.app.ledger.TransactionType;
import com.app.shared.Money;
import java.util.Currency;
import java.util.List;
import java.util.Set;

/** Balances are derived from immutable entries; there is no mutable balance field anywhere. */
public final class WalletCalculator {

    public record Wallet(Money totalSpending, Money amountPaid, Money outstanding, Money companyContributions) {}

    private static final Set<TransactionType> CHARGES =
            Set.of(TransactionType.ORDER_CHARGE, TransactionType.BUFFET_CHARGE, TransactionType.CANCELLATION_ADJUSTMENT, TransactionType.CORRECTION);
    private static final Set<TransactionType> SETTLEMENTS =
            Set.of(TransactionType.EMPLOYEE_PAYMENT, TransactionType.CASH_COLLECTION, TransactionType.REFUND);

    private WalletCalculator() {}

    /** @param entries all entries about one employee (other employees' entries must not be passed in) */
    public static Wallet compute(List<LedgerEntry> entries, Currency currency) {
        Money spending = Money.zero(currency), paid = Money.zero(currency), outstanding = Money.zero(currency), company = Money.zero(currency);
        for (LedgerEntry e : entries) {
            if (e.account() == EMPLOYEE_RECEIVABLE) {
                outstanding = outstanding.plus(e.amount());
                if (CHARGES.contains(e.transactionType())) spending = spending.plus(e.amount());
                if (SETTLEMENTS.contains(e.transactionType())) paid = paid.minus(e.amount());
            } else if (e.account() == COMPANY_SUBSIDY_EXPENSE && CHARGES.contains(e.transactionType())) {
                company = company.plus(e.amount());
            }
        }
        return new Wallet(spending, paid, outstanding, company);
    }
}
