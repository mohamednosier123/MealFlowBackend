package com.app.company.domain;

import com.app.shared.DomainException;
import java.util.UUID;

public record Company(UUID id, String name, boolean active) {
    public Company {
        if (id == null) throw new DomainException("Company id is required");
        if (name == null || name.isBlank()) throw new DomainException("Company name is required");
    }
}
