package com.app.identity.application;

import com.app.identity.domain.PasswordHasher;
import com.app.identity.domain.User;
import com.app.identity.domain.UserRepository;
import com.app.shared.UnauthorizedException;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class AuthService {

    public record LoginResult(User user) {}

    private final UserRepository users;
    private final PasswordHasher hasher;
    AuthService(UserRepository users, PasswordHasher hasher) {
        this.users = users;
        this.hasher = hasher;
    }

    public LoginResult login(String email, String password) {
        var found = users.findByEmail(email.trim().toLowerCase(Locale.ROOT));
        // TEMP-DIAG
        org.slf4j.LoggerFactory.getLogger("login-diag").warn("LOGINDIAG email={} found={} active={} hashLen={} matches={}", email, found.isPresent(),
                found.map(User::active).orElse(null), found.map(u -> u.passwordHash() == null ? -1 : u.passwordHash().length()).orElse(null),
                found.map(u -> hasher.matches(password, u.passwordHash())).orElse(null));
        User user = found
                .filter(User::active)
                .filter(u -> hasher.matches(password, u.passwordHash()))
                .orElseThrow(() -> new UnauthorizedException("Invalid credentials"));
        return new LoginResult(user);
    }
}
