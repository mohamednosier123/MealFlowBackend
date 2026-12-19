package com.app.identity.domain;

import com.app.identity.Role;
import com.app.shared.DomainException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record User(UUID id, UUID tenantId, String email, String passwordHash, Set<Role> roles, boolean active) {
    public User {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(passwordHash, "passwordHash");
        if (email == null || email.isBlank()) throw new DomainException("Email is required");
        if (roles == null || roles.isEmpty()) throw new DomainException("At least one role is required");
        roles = Set.copyOf(roles);
    }
}
