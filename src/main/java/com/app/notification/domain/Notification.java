package com.app.notification.domain;

import java.time.Instant;
import java.util.UUID;

public record Notification(UUID id, UUID tenantId, UUID employeeId, String type, String title, String body, String targetType, String targetId,
                           boolean read, Instant createdAt) {}
