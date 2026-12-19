package com.app.ai;

import java.time.Instant;

public record AssistantMessageView(String role, String text, Instant createdAt) {}
