package com.app.company.domain;

import com.app.shared.DomainException;
import java.util.UUID;

public record Employee(UUID id, UUID tenantId, UUID userId, UUID departmentId, String fullName, String email, boolean active) {
    public Employee {
        if (id == null || tenantId == null || userId == null) throw new DomainException("Employee id, tenant and user are required");
        if (fullName == null || fullName.isBlank()) throw new DomainException("Employee name is required");
    }
}
