package com.app.notification;

import java.util.List;
import java.util.UUID;

public interface NotificationApi {
    List<NotificationView> list(UUID tenantId, UUID employeeId, int page, int size);
    long unreadCount(UUID tenantId, UUID employeeId);
    void markRead(UUID tenantId, UUID employeeId, UUID notificationId);
    void markAllRead(UUID tenantId, UUID employeeId);

    /** Registers (or moves) a phone for push messages; the language decides the language of every notification for this person. */
    void registerDevice(UUID tenantId, UUID employeeId, String token, String platform, String language);
    void unregisterDevice(String token);
}
