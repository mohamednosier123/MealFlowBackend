package com.app.identity;

import java.util.Set;
import java.util.UUID;

public record UserView(UUID id, UUID tenantId, String email, Set<Role> roles) {}
