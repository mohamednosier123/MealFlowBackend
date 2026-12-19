package com.app.ledger;

import java.util.UUID;

/** {@code replayed} is true when the idempotency key was already used and the original transaction is returned unchanged. */
public record PostedTransaction(UUID transactionId, boolean replayed) {}
