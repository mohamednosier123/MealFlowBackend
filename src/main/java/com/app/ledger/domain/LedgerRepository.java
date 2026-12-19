package com.app.ledger.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LedgerRepository {
    LedgerTransaction save(LedgerTransaction transaction);
    Optional<LedgerTransaction> findByIdempotencyKey(UUID tenantId, String key);
    Optional<LedgerTransaction> findById(UUID tenantId, UUID transactionId);
    boolean isReversed(UUID tenantId, UUID transactionId);

    /** Receivable and subsidy entries about the employee, oldest first. */
    List<LedgerEntry> findEmployeeEntries(UUID tenantId, UUID employeeId);

    /** Receivable entries about the employee, newest first. */
    List<LedgerEntry> findEmployeeHistory(UUID tenantId, UUID employeeId, int page, int size);
}
