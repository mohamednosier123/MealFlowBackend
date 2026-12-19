package com.app.identity;

import java.util.Set;
import java.util.UUID;

public record RegisterUserCommand(UUID tenantId, String email, String rawPassword, Set<Role> roles) {}
