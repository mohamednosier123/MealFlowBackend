package com.app.ordering;

import java.time.Instant;
import java.util.UUID;

/** {@code payload} carries the detail of system messages (who was invited, which items changed); the app words them in the reader's language. */
public record GroupMessageView(UUID id, GroupMessageKind kind, UUID senderId, String senderName, String text, String payload, String status, Instant createdAt) {}
