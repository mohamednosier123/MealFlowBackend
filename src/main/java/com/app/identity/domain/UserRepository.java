package com.app.identity.domain;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository {
    User save(User user);
    Optional<User> findById(UUID id);
    Optional<User> findByEmail(String email);
    boolean existsByEmail(String email);
    java.util.List<User> findByTenantAndRole(UUID tenantId, com.app.identity.Role role);
}
