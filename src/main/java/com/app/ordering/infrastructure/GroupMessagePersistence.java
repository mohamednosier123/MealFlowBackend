package com.app.ordering.infrastructure;

import com.app.ordering.GroupMessageKind;
import com.app.ordering.domain.GroupMessage;
import com.app.ordering.domain.GroupMessageRepository;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "ordering", name = "group_order_messages")
class GroupMessageEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "group_order_id", nullable = false) UUID groupOrderId;
    @Enumerated(EnumType.STRING) @Column(nullable = false) GroupMessageKind kind;
    @Column(name = "sender_id") UUID senderId;
    String text;
    String payload;
    String status;
    @Column(name = "created_at", nullable = false) Instant createdAt;

    protected GroupMessageEntity() {}

    static GroupMessageEntity from(GroupMessage m) {
        GroupMessageEntity e = new GroupMessageEntity();
        e.id = m.id(); e.tenantId = m.tenantId(); e.groupOrderId = m.groupOrderId(); e.kind = m.kind(); e.senderId = m.senderId();
        e.text = m.text(); e.payload = m.payload(); e.status = m.status(); e.createdAt = m.createdAt();
        return e;
    }

    GroupMessage toDomain() { return new GroupMessage(id, tenantId, groupOrderId, kind, senderId, text, payload, status, createdAt); }
}

interface SpringDataGroupMessageRepository extends JpaRepository<GroupMessageEntity, UUID> {
    List<GroupMessageEntity> findByTenantIdAndGroupOrderIdAndCreatedAtAfterOrderByCreatedAtAsc(UUID tenantId, UUID groupOrderId, Instant after, Pageable page);
}

@Repository
class JpaGroupMessageRepository implements GroupMessageRepository {
    private final SpringDataGroupMessageRepository jpa;

    JpaGroupMessageRepository(SpringDataGroupMessageRepository jpa) { this.jpa = jpa; }

    @Override public GroupMessage save(GroupMessage m) { return jpa.save(GroupMessageEntity.from(m)).toDomain(); }

    @Override
    public List<GroupMessage> find(UUID tenantId, UUID groupOrderId, Instant after, int limit) {
        return jpa.findByTenantIdAndGroupOrderIdAndCreatedAtAfterOrderByCreatedAtAsc(tenantId, groupOrderId, after == null ? Instant.EPOCH : after,
                PageRequest.of(0, Math.min(Math.max(limit, 1), 300))).stream().map(GroupMessageEntity::toDomain).toList();
    }
}
