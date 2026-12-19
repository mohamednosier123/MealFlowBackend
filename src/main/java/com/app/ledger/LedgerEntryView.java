package com.app.ledger;

import com.app.shared.Money;
import java.time.Instant;
import java.util.UUID;

public record LedgerEntryView(UUID transactionId, TransactionType type, LedgerAccount account, UUID orderId,
                              Money amount, String memo, Instant createdAt) {}
