package com.app.ordering.infrastructure;

import com.app.ordering.CallChannel;
import com.app.ordering.domain.OrderCall;
import com.app.ordering.domain.OrderCallRepository;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "ordering", name = "order_calls")
class OrderCallEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "target_kind", nullable = false) String targetKind;
    @Column(name = "target_id", nullable = false) UUID targetId;
    @Column(name = "vendor_id", nullable = false) UUID vendorId;
    @Column(name = "vendor_name", nullable = false) String vendorName;
    @Column(name = "caller_id", nullable = false) UUID callerId;
    @Enumerated(EnumType.STRING) @Column(nullable = false) CallChannel channel;
    @Column(nullable = false) String status;
    @Column(name = "room_url") String roomUrl;
    String outcome;
    @Column(name = "eta_minutes") Integer etaMinutes;
    String note;
    @Column(name = "created_at", nullable = false) Instant createdAt;
    @Column(name = "answered_at") Instant answeredAt;
    @Column(name = "ended_at") Instant endedAt;

    protected OrderCallEntity() {}

    static OrderCallEntity from(OrderCall c) {
        OrderCallEntity e = new OrderCallEntity();
        e.id = c.id(); e.tenantId = c.tenantId(); e.targetKind = c.targetKind(); e.targetId = c.targetId(); e.vendorId = c.vendorId(); e.vendorName = c.vendorName();
        e.callerId = c.callerId(); e.channel = c.channel(); e.status = c.status(); e.roomUrl = c.roomUrl(); e.outcome = c.outcome(); e.etaMinutes = c.etaMinutes();
        e.note = c.note(); e.createdAt = c.createdAt(); e.answeredAt = c.answeredAt(); e.endedAt = c.endedAt();
        return e;
    }

    OrderCall toDomain() {
        return new OrderCall(id, tenantId, targetKind, targetId, vendorId, vendorName, callerId, channel, status, roomUrl, outcome, etaMinutes, note, createdAt, answeredAt, endedAt);
    }
}

interface SpringDataOrderCallRepository extends JpaRepository<OrderCallEntity, UUID> {
    Optional<OrderCallEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    List<OrderCallEntity> findByTenantIdAndTargetKindAndTargetIdOrderByCreatedAtDesc(UUID tenantId, String targetKind, UUID targetId);
}

@Repository
class JpaOrderCallRepository implements OrderCallRepository {
    private final SpringDataOrderCallRepository jpa;

    JpaOrderCallRepository(SpringDataOrderCallRepository jpa) { this.jpa = jpa; }

    @Override public OrderCall save(OrderCall c) { return jpa.save(OrderCallEntity.from(c)).toDomain(); }
    @Override public Optional<OrderCall> findById(UUID t, UUID id) { return jpa.findByTenantIdAndId(t, id).map(OrderCallEntity::toDomain); }

    @Override
    public List<OrderCall> findByTarget(UUID t, String kind, UUID targetId) {
        return jpa.findByTenantIdAndTargetKindAndTargetIdOrderByCreatedAtDesc(t, kind, targetId).stream().map(OrderCallEntity::toDomain).toList();
    }
}
