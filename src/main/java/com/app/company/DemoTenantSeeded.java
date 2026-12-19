package com.app.company;

import java.util.UUID;

/** Published once by the dev seeder so other modules can add their own demo data for the same tenant. Dev profile only. */
public record DemoTenantSeeded(UUID tenantId) {}
