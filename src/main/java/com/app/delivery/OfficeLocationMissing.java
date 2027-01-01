package com.app.delivery;

import java.util.List;
import java.util.UUID;

/** A driver was assigned while the company has no office location; these administrators can set it. */
public record OfficeLocationMissing(UUID tenantId, List<UUID> adminIds) {}
