package com.app.ai.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Draft(UUID id, UUID tenantId, UUID employeeId, UUID vendorId, String status, List<RuleBrain.DraftItem> items, Instant createdAt) {}
