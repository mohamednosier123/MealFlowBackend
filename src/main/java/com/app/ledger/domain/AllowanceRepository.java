package com.app.ledger.domain;

import com.app.ledger.AllowancePolicy;
import java.util.Optional;
import java.util.UUID;

public interface AllowanceRepository {
    Optional<AllowancePolicy> findCompanyDefault(UUID tenantId);
    Optional<AllowancePolicy> findForEmployee(UUID tenantId, UUID employeeId);
    AllowancePolicy save(UUID tenantId, AllowancePolicy policy);
}
