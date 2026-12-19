package com.app.notification.domain;

import java.util.List;
import java.util.UUID;

public interface NotificationRepository {
    Notification save(Notification notification);
    List<Notification> find(UUID tenantId, UUID employeeId, int page, int size);
    long countUnread(UUID tenantId, UUID employeeId);
    void markRead(UUID tenantId, UUID employeeId, UUID notificationId);
    void markAllRead(UUID tenantId, UUID employeeId);
}
