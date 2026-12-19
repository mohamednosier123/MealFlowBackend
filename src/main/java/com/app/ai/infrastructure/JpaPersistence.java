package com.app.ai.infrastructure;

import com.app.ai.domain.AssistantRepository;
import com.app.ai.domain.Draft;
import com.app.ai.domain.RuleBrain.DraftItem;
import com.app.ai.domain.StoredMessage;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "ai", name = "messages")
class MessageEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "employee_id", nullable = false) UUID employeeId;
    @Column(nullable = false) String role;
    @Column(nullable = false) String text;
    @Column(name = "created_at", nullable = false) Instant createdAt;
    protected MessageEntity() {}
}

@Entity
@Table(schema = "ai", name = "drafts")
class DraftEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "employee_id", nullable = false) UUID employeeId;
    @Column(name = "vendor_id", nullable = false) UUID vendorId;
    @Column(nullable = false) String status;
    @Column(name = "created_at", nullable = false) Instant createdAt;
    protected DraftEntity() {}
}

@Entity
@Table(schema = "ai", name = "draft_lines")
class DraftLineEntity {
    @Id UUID id;
    @Column(name = "draft_id", nullable = false) UUID draftId;
    @Column(name = "item_id", nullable = false) UUID itemId;
    @Column(nullable = false) int quantity;
    protected DraftLineEntity() {}
}

@Entity
@Table(schema = "ai", name = "saved_orders")
class SavedOrderEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "employee_id", nullable = false) UUID employeeId;
    @Column(name = "vendor_id", nullable = false) UUID vendorId;
    @Column(name = "created_at", nullable = false) Instant createdAt;
    protected SavedOrderEntity() {}
}

@Entity
@Table(schema = "ai", name = "saved_order_lines")
class SavedLineEntity {
    @Id UUID id;
    @Column(name = "saved_order_id", nullable = false) UUID savedOrderId;
    @Column(name = "item_id", nullable = false) UUID itemId;
    @Column(nullable = false) int quantity;
    protected SavedLineEntity() {}
}

interface SpringDataMessageRepository extends JpaRepository<MessageEntity, UUID> {
    List<MessageEntity> findByTenantIdAndEmployeeId(UUID tenantId, UUID employeeId, org.springframework.data.domain.Pageable pageable);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from MessageEntity m where m.tenantId = :t and m.employeeId = :e")
    void deleteAllOf(@Param("t") UUID tenantId, @Param("e") UUID employeeId);
}

interface SpringDataDraftRepository extends JpaRepository<DraftEntity, UUID> {
    Optional<DraftEntity> findByIdAndTenantIdAndEmployeeId(UUID id, UUID tenantId, UUID employeeId);
    Optional<DraftEntity> findFirstByTenantIdAndEmployeeIdAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(UUID tenantId, UUID employeeId, String status, Instant since);
}

interface SpringDataDraftLineRepository extends JpaRepository<DraftLineEntity, UUID> {
    List<DraftLineEntity> findByDraftId(UUID draftId);
}

interface SpringDataSavedOrderRepository extends JpaRepository<SavedOrderEntity, UUID> {
    List<SavedOrderEntity> findByTenantIdAndEmployeeId(UUID tenantId, UUID employeeId);
    Optional<SavedOrderEntity> findByTenantIdAndEmployeeIdAndVendorId(UUID tenantId, UUID employeeId, UUID vendorId);
}

interface SpringDataSavedLineRepository extends JpaRepository<SavedLineEntity, UUID> {
    List<SavedLineEntity> findBySavedOrderIdIn(Collection<UUID> ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from SavedLineEntity l where l.savedOrderId = :id")
    void deleteAllOf(@Param("id") UUID savedOrderId);
}

@Repository
class JpaAssistantRepository implements AssistantRepository {
    private final SpringDataMessageRepository messages;
    private final SpringDataDraftRepository drafts;
    private final SpringDataDraftLineRepository draftLines;
    private final SpringDataSavedOrderRepository saved;
    private final SpringDataSavedLineRepository savedLines;

    JpaAssistantRepository(SpringDataMessageRepository messages, SpringDataDraftRepository drafts, SpringDataDraftLineRepository draftLines,
                           SpringDataSavedOrderRepository saved, SpringDataSavedLineRepository savedLines) {
        this.messages = messages;
        this.drafts = drafts;
        this.draftLines = draftLines;
        this.saved = saved;
        this.savedLines = savedLines;
    }

    @Override
    public void saveMessage(UUID tenantId, UUID employeeId, String role, String text) {
        MessageEntity m = new MessageEntity();
        m.id = UUID.randomUUID(); m.tenantId = tenantId; m.employeeId = employeeId; m.role = role; m.text = text; m.createdAt = Instant.now();
        messages.save(m);
    }

    @Override
    public List<StoredMessage> history(UUID tenantId, UUID employeeId, int limit) {
        List<MessageEntity> newestFirst = messages.findByTenantIdAndEmployeeId(tenantId, employeeId, PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "createdAt")));
        return newestFirst.stream().sorted((a, b) -> a.createdAt.compareTo(b.createdAt)).map(m -> new StoredMessage(m.role, m.text, m.createdAt)).toList();
    }

    @Override public void clearHistory(UUID tenantId, UUID employeeId) { messages.deleteAllOf(tenantId, employeeId); }

    @Override
    public Draft saveDraft(Draft d) {
        DraftEntity e = new DraftEntity();
        e.id = d.id(); e.tenantId = d.tenantId(); e.employeeId = d.employeeId(); e.vendorId = d.vendorId(); e.status = d.status(); e.createdAt = d.createdAt();
        drafts.saveAndFlush(e);
        draftLines.saveAll(d.items().stream().map(i -> {
            DraftLineEntity l = new DraftLineEntity();
            l.id = UUID.randomUUID(); l.draftId = d.id(); l.itemId = i.itemId(); l.quantity = i.quantity();
            return l;
        }).toList());
        return d;
    }

    @Override
    public Optional<Draft> latestPendingDraft(UUID tenantId, UUID employeeId, Instant since) {
        return drafts.findFirstByTenantIdAndEmployeeIdAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(tenantId, employeeId, "PENDING", since)
                .map(e -> new Draft(e.id, e.tenantId, e.employeeId, e.vendorId, e.status,
                        draftLines.findByDraftId(e.id).stream().map(l -> new DraftItem(l.itemId, l.quantity)).toList(), e.createdAt));
    }

    @Override
    public Optional<Draft> findDraft(UUID tenantId, UUID employeeId, UUID draftId) {
        return drafts.findByIdAndTenantIdAndEmployeeId(draftId, tenantId, employeeId).map(e -> new Draft(e.id, e.tenantId, e.employeeId, e.vendorId, e.status,
                draftLines.findByDraftId(e.id).stream().map(l -> new DraftItem(l.itemId, l.quantity)).toList(), e.createdAt));
    }

    @Override
    public void markDraft(UUID draftId, String status) { drafts.findById(draftId).ifPresent(e -> { e.status = status; drafts.save(e); }); }

    @Override
    public void saveUsual(UUID tenantId, UUID employeeId, UUID vendorId, List<DraftItem> items) {
        SavedOrderEntity order = saved.findByTenantIdAndEmployeeIdAndVendorId(tenantId, employeeId, vendorId).orElseGet(() -> {
            SavedOrderEntity n = new SavedOrderEntity();
            n.id = UUID.randomUUID(); n.tenantId = tenantId; n.employeeId = employeeId; n.vendorId = vendorId; n.createdAt = Instant.now();
            return saved.saveAndFlush(n);
        });
        savedLines.deleteAllOf(order.id);
        savedLines.saveAll(items.stream().map(i -> {
            SavedLineEntity l = new SavedLineEntity();
            l.id = UUID.randomUUID(); l.savedOrderId = order.id; l.itemId = i.itemId(); l.quantity = i.quantity();
            return l;
        }).toList());
    }

    @Override
    public Map<UUID, List<DraftItem>> savedUsuals(UUID tenantId, UUID employeeId) {
        List<SavedOrderEntity> orders = saved.findByTenantIdAndEmployeeId(tenantId, employeeId);
        if (orders.isEmpty()) return Map.of();
        Map<UUID, List<SavedLineEntity>> lines = savedLines.findBySavedOrderIdIn(orders.stream().map(o -> o.id).toList()).stream()
                .collect(Collectors.groupingBy(l -> l.savedOrderId));
        Map<UUID, List<DraftItem>> result = new HashMap<>();
        for (SavedOrderEntity o : orders) {
            result.put(o.vendorId, lines.getOrDefault(o.id, List.of()).stream().map(l -> new DraftItem(l.itemId, l.quantity)).toList());
        }
        return result;
    }
}
