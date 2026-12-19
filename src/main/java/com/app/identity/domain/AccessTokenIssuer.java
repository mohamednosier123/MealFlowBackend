package com.app.identity.domain;

import java.time.Instant;

public interface AccessTokenIssuer {
    IssuedToken issue(User user);

    record IssuedToken(String value, Instant expiresAt) {}
}
