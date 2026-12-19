package com.app.shared;

import java.util.Optional;
import java.util.UUID;

/** Tenant of the current request, filled from the JWT by the security filter. Never read it from request bodies. */
public final class TenantContext {
    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    public static void set(UUID tenantId) { CURRENT.set(tenantId); }
    public static void clear() { CURRENT.remove(); }
    public static Optional<UUID> current() { return Optional.ofNullable(CURRENT.get()); }
    public static UUID require() {
        return current().orElseThrow(() -> new UnauthorizedException("No tenant in security context"));
    }
}
