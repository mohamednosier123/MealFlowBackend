package com.app.identity.application;

import com.app.identity.IdentityApi;
import com.app.identity.RegisterUserCommand;
import com.app.identity.UserView;
import com.app.identity.domain.PasswordHasher;
import com.app.identity.domain.User;
import com.app.identity.domain.UserRepository;
import com.app.shared.ConflictException;
import com.app.shared.NotFoundException;
import com.app.shared.DomainException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class IdentityService implements IdentityApi {

    private static final int MIN_PASSWORD_LENGTH = 10;

    private final UserRepository users;
    private final PasswordHasher hasher;

    IdentityService(UserRepository users, PasswordHasher hasher) {
        this.users = users;
        this.hasher = hasher;
    }

    @Override
    @Transactional
    public void setActive(UUID userId, boolean active) {
        User u = users.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        users.save(new User(u.id(), u.tenantId(), u.email(), u.passwordHash(), u.roles(), active));
    }

    @Override
    public UserView registerUser(RegisterUserCommand c) {
        String email = c.email() == null ? "" : c.email().trim().toLowerCase(Locale.ROOT);
        if (c.rawPassword() == null || c.rawPassword().length() < MIN_PASSWORD_LENGTH
                || c.rawPassword().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new DomainException("Password must be at least " + MIN_PASSWORD_LENGTH + " characters and no more than 72 UTF-8 bytes");
        }
        if (users.existsByEmail(email)) throw new ConflictException("Email already registered");
        User user = new User(UUID.randomUUID(), c.tenantId(), email, hasher.hash(c.rawPassword()), c.roles(), true);
        return toView(users.save(user));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserView> findUser(UUID userId) {
        return users.findById(userId).map(IdentityService::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserView> findByEmail(String email) {
        return users.findByEmail(email.trim().toLowerCase(Locale.ROOT)).map(IdentityService::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UserView> usersWithRole(UUID tenantId, com.app.identity.Role role) {
        return users.findByTenantAndRole(tenantId, role).stream().map(IdentityService::toView).toList();
    }

    private static UserView toView(User u) {
        return new UserView(u.id(), u.tenantId(), u.email(), u.roles());
    }
}
