package com.app.ledger.domain;

import com.app.ledger.TransactionType;
import com.app.shared.DomainException;
import com.app.shared.Money;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A balanced set of entries: the amounts always add up to exactly zero. The database enforces the same rule. */
public record LedgerTransaction(UUID id, UUID tenantId, TransactionType type, String idempotencyKey, UUID orderId,
                                UUID actorId, UUID reversesTransactionId, Instant createdAt, List<LedgerEntry> entries) {
    public LedgerTransaction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(createdAt, "createdAt");
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw new DomainException("An idempotency key is required");
        if (entries == null || entries.isEmpty()) throw new DomainException("A transaction needs at least one entry");
        entries = List.copyOf(entries);
        var currency = entries.get(0).amount().currency();
        Money sum = Money.zero(currency);
        for (LedgerEntry e : entries) {
            if (!e.transactionId().equals(id) || !e.tenantId().equals(tenantId)) throw new DomainException("Entry does not belong to this transaction");
            if (!e.amount().currency().equals(currency)) throw new DomainException("All entries of a transaction share one currency");
            sum = sum.plus(e.amount());
        }
        if (!sum.isZero()) throw new DomainException("Unbalanced ledger transaction, sum = " + sum);
    }
}
