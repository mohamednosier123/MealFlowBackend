package com.app.company.domain;

import com.app.shared.DomainException;
import java.util.UUID;

public record Department(UUID id, UUID tenantId, String name) {
    public Department {
        if (id == null || tenantId == null) throw new DomainException("Department id and tenant are required");
        if (name == null || name.isBlank()) throw new DomainException("Department name is required");
    }
}
