package com.app.company.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EmployeeRepository {
    Employee save(Employee employee);
    Optional<Employee> findByTenantAndId(UUID tenantId, UUID id);
    Optional<Employee> findByTenantAndUser(UUID tenantId, UUID userId);
    List<Employee> findAllByTenant(UUID tenantId);
}
