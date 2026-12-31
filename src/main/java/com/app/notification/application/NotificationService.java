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
    private final org.springframework.jdbc.core.JdbcTemplate db;

    NotificationService(NotificationRepository notifications, DeviceRepository devices,
                        org.springframework.jdbc.core.JdbcTemplate db) {
        this.notifications = notifications;
        this.devices = devices;
        this.db = db;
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
        rememberLanguage(tenantId, employeeId, language);
        devices.upsert(tenantId, employeeId, token, platform == null ? "android" : platform, "ar".equalsIgnoreCase(language) ? "ar" : "en");
    }

    @Override
    public void unregisterDevice(String token) { devices.deleteByToken(token); }

    /** The language outlives the device: it is what a notification falls back to when no phone is registered. */
    private void rememberLanguage(UUID tenantId, UUID employeeId, String language) {
        String lang = "ar".equalsIgnoreCase(language) ? "ar" : "en";
        db.update("insert into notification.employee_language(tenant_id,employee_id,language) values(?,?,?) "
                + "on conflict(tenant_id,employee_id) do update set language=excluded.language, updated_at=now()",
                tenantId, employeeId, lang);
    }

    /** The language this person last used, or null when the app has never told us. */
    public String languageOf(UUID tenantId, UUID employeeId) {
        return db.query("select language from notification.employee_language where tenant_id=? and employee_id=?",
                (rs, n) -> rs.getString(1), tenantId, employeeId).stream().findFirst().orElse(null);
    }
}
