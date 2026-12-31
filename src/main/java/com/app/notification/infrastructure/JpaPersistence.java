package com.app.notification.infrastructure;

import com.app.notification.domain.Device;
import com.app.notification.domain.DeviceRepository;
import com.app.notification.domain.Notification;
import com.app.notification.domain.NotificationRepository;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "notification", name = "notifications")
class NotificationEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "employee_id", nullable = false) UUID employeeId;
    @Column(nullable = false) String type;
    @Column(nullable = false) String title;
    @Column(nullable = false) String body;
    @Column(name = "target_type") String targetType;
    @Column(name = "target_id") String targetId;
    @Column(name = "is_read", nullable = false) boolean read;
    @Column(name = "created_at", nullable = false) Instant createdAt;

    protected NotificationEntity() {}

    static NotificationEntity from(Notification n) {
        NotificationEntity e = new NotificationEntity();
        e.id = n.id(); e.tenantId = n.tenantId(); e.employeeId = n.employeeId(); e.type = n.type(); e.title = n.title(); e.body = n.body();
        e.targetType = n.targetType(); e.targetId = n.targetId(); e.read = n.read(); e.createdAt = n.createdAt();
        return e;
    }

    Notification toDomain() { return new Notification(id, tenantId, employeeId, type, title, body, targetType, targetId, read, createdAt); }
}

@Entity
@Table(schema = "notification", name = "device_tokens")
class DeviceEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "employee_id", nullable = false) UUID employeeId;
    @Column(nullable = false) String token;
    @Column(nullable = false) String platform;
    @Column(nullable = false) String language;
    @Column(name = "updated_at", nullable = false) Instant updatedAt;

    protected DeviceEntity() {}
}

interface SpringDataNotificationRepository extends JpaRepository<NotificationEntity, UUID> {
    List<NotificationEntity> findByTenantIdAndEmployeeId(UUID tenantId, UUID employeeId, org.springframework.data.domain.Pageable pageable);
    long countByTenantIdAndEmployeeIdAndReadFalse(UUID tenantId, UUID employeeId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update NotificationEntity n set n.read = true where n.tenantId = :t and n.employeeId = :e and n.id = :id")
    void markRead(@Param("t") UUID tenantId, @Param("e") UUID employeeId, @Param("id") UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update NotificationEntity n set n.read = true where n.tenantId = :t and n.employeeId = :e and n.read = false")
    void markAll(@Param("t") UUID tenantId, @Param("e") UUID employeeId);
}

interface SpringDataDeviceRepository extends JpaRepository<DeviceEntity, UUID> {
    java.util.Optional<DeviceEntity> findByToken(String token);
    List<DeviceEntity> findByTenantIdAndEmployeeIdIn(UUID tenantId, Collection<UUID> employeeIds);
    void deleteByToken(String token);
}

@Repository
class JpaNotificationRepository implements NotificationRepository {
    private final SpringDataNotificationRepository jpa;

    JpaNotificationRepository(SpringDataNotificationRepository jpa) { this.jpa = jpa; }

    @Override public Notification save(Notification n) { return jpa.save(NotificationEntity.from(n)).toDomain(); }

    @Override
    public List<Notification> find(UUID tenantId, UUID employeeId, int page, int size) {
        return jpa.findByTenantIdAndEmployeeId(tenantId, employeeId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt")))
                .stream().map(NotificationEntity::toDomain).toList();
    }

    @Override public long countUnread(UUID t, UUID e) { return jpa.countByTenantIdAndEmployeeIdAndReadFalse(t, e); }
    @Override public void markRead(UUID t, UUID e, UUID id) { jpa.markRead(t, e, id); }
    @Override public void markAllRead(UUID t, UUID e) { jpa.markAll(t, e); }
}

@Repository
class JpaDeviceRepository implements DeviceRepository {
    private final SpringDataDeviceRepository jpa;

    JpaDeviceRepository(SpringDataDeviceRepository jpa) { this.jpa = jpa; }

    @Override
    public void upsert(UUID tenantId, UUID employeeId, String token, String platform, String language) {
        DeviceEntity d = jpa.findByToken(token).orElseGet(() -> { DeviceEntity n = new DeviceEntity(); n.id = UUID.randomUUID(); n.token = token; return n; });
        d.tenantId = tenantId; d.employeeId = employeeId; d.platform = platform; d.language = language; d.updatedAt = Instant.now();
        jpa.save(d);
    }

    @Override
    public List<Device> findByEmployees(UUID tenantId, Collection<UUID> employeeIds) {
        return jpa.findByTenantIdAndEmployeeIdIn(tenantId, employeeIds).stream()
                .sorted((a, b) -> b.updatedAt.compareTo(a.updatedAt))     // the most recently used phone decides the language
                .map(d -> new Device(d.employeeId, d.token, d.platform, d.language)).toList();
    }

    // Called from the outbox worker, which runs outside a transaction: a delete needs one of its own, or a token
    // Firebase has already retired would fail the whole batch instead of just leaving the list.
    @Override @org.springframework.transaction.annotation.Transactional
    public void deleteByToken(String token) { jpa.deleteByToken(token); }
}
