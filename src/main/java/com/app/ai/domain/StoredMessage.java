package com.app.ai.domain;

import java.time.Instant;

public record StoredMessage(String role, String text, Instant createdAt) {}
