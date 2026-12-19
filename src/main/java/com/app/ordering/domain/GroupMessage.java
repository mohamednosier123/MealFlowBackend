package com.app.ordering.domain;

import com.app.ordering.GroupMessageKind;
import java.time.Instant;
import java.util.UUID;

public record GroupMessage(UUID id, UUID tenantId, UUID groupOrderId, GroupMessageKind kind, UUID senderId, String text, String payload,
                           String status, Instant createdAt) {}
