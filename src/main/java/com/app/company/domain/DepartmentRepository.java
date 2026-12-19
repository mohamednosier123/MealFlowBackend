package com.app.company.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DepartmentRepository {
    Department save(Department department);
    Optional<Department> findByTenantAndId(UUID tenantId, UUID id);
    List<Department> findAllByTenant(UUID tenantId);
    boolean existsByTenantAndName(UUID tenantId, String name);
}
