package com.app.notification;

import java.time.Instant;
import java.util.UUID;

/** targetType tells the app where to go when it is tapped: GROUP_ORDER, GROUP_CHAT, ORDER or VENDOR_ORDERS. */
public record NotificationView(UUID id, String type, String title, String body, String targetType, String targetId, boolean read, Instant createdAt) {}
