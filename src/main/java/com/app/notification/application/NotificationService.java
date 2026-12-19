package com.app.notification.application;

import com.app.notification.NotificationApi;
import com.app.notification.NotificationView;
import com.app.notification.domain.DeviceRepository;
import com.app.notification.domain.NotificationRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class NotificationService implements NotificationApi {

    private final NotificationRepository notifications;
    private final DeviceRepository devices;

    NotificationService(NotificationRepository notifications, DeviceRepository devices) {
        this.notifications = notifications;
        this.devices = devices;
    }

    @Override
    @Transactional(readOnly = true)
    public List<NotificationView> list(UUID tenantId, UUID employeeId, int page, int size) {
        return notifications.find(tenantId, employeeId, page, size).stream()
                .map(n -> new NotificationView(n.id(), n.type(), n.title(), n.body(), n.targetType(), n.targetId(), n.read(), n.createdAt())).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public long unreadCount(UUID tenantId, UUID employeeId) { return notifications.countUnread(tenantId, employeeId); }

    @Override
    public void markRead(UUID tenantId, UUID employeeId, UUID notificationId) { notifications.markRead(tenantId, employeeId, notificationId); }

    @Override
    public void markAllRead(UUID tenantId, UUID employeeId) { notifications.markAllRead(tenantId, employeeId); }

    @Override
    public void registerDevice(UUID tenantId, UUID employeeId, String token, String platform, String language) {
        devices.upsert(tenantId, employeeId, token, platform == null ? "android" : platform, "ar".equalsIgnoreCase(language) ? "ar" : "en");
    }

    @Override
    public void unregisterDevice(String token) { devices.deleteByToken(token); }
}
