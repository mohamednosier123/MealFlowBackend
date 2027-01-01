package com.app.identity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Public contract of the Identity module. Other modules must use only this, never its repositories. */
public interface IdentityApi {
    UserView registerUser(RegisterUserCommand command);
    Optional<UserView> findUser(UUID userId);
    Optional<UserView> findByEmail(String email);
    List<UserView> usersWithRole(UUID tenantId, Role role);

    /** Turning an account off, or back on. Nothing is deleted: the history of what the person did has to stay readable. */
    void setActive(UUID userId, boolean active);
}
