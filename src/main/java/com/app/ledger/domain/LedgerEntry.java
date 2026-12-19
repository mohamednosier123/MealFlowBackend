package com.app.ledger.domain;

import com.app.ledger.LedgerAccount;
import com.app.ledger.TransactionType;
import com.app.shared.Money;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One immutable line of a transaction. {@code employeeId} is the employee the line is about (or the cash holder for CASH_ON_HAND). */
public record LedgerEntry(UUID id, UUID tenantId, UUID transactionId, TransactionType transactionType, LedgerAccount account,
                          UUID employeeId, UUID orderId, Money amount, String memo, Instant createdAt) {
    public LedgerEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(transactionId, "transactionId");
        Objects.requireNonNull(transactionType, "transactionType");
        Objects.requireNonNull(account, "account");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
