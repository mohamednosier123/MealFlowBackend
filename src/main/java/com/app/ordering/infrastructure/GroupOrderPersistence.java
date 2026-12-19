package com.app.ordering.infrastructure;

import com.app.ordering.GroupOrderStatus;
import com.app.ordering.domain.GroupOrder;
import com.app.ordering.domain.GroupOrder.Line;
import com.app.ordering.domain.GroupOrder.Member;
import com.app.ordering.domain.GroupOrder.Share;
import com.app.ordering.domain.GroupOrderRepository;
import com.app.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "ordering", name = "group_orders")
class GroupOrderEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "organizer_id", nullable = false) UUID organizerId;
    @Column(name = "vendor_id", nullable = false) UUID vendorId;
    @Column(name = "vendor_name", nullable = false) String vendorName;
    @Column(nullable = false) String title;
    @Column(name = "share_code", nullable = false) String shareCode;
    @Enumerated(EnumType.STRING) @Column(nullable = false) GroupOrderStatus status;
    @Column(name = "delivery_fee", nullable = false) BigDecimal deliveryFee;
    @Column(name = "charge_version", nullable = false) int chargeVersion;
    @Column(name = "ledger_transaction_id") UUID ledgerTransactionId;
    @Column(name = "created_at", nullable = false) Instant createdAt;
    @Column(name = "closes_at") Instant closesAt;
    @Column(name = "confirmed_at") Instant confirmedAt;
    @Column(name = "confirmed_by") UUID confirmedBy;
    @Version Long version;

    protected GroupOrderEntity() {}

    void apply(UUID tenant, GroupOrder o) {
        id = o.id(); tenantId = tenant; organizerId = o.organizerId(); vendorId = o.vendorId(); vendorName = o.vendorName();
        title = o.title(); shareCode = o.shareCode(); status = o.status(); deliveryFee = o.deliveryFee().amount();
        chargeVersion = o.chargeVersion(); ledgerTransactionId = o.ledgerTransactionId(); createdAt = o.createdAt(); closesAt=o.closesAt();
        confirmedAt = o.confirmedAt(); confirmedBy = o.confirmedBy();
    }
}

@Entity
@Table(schema = "ordering", name = "group_order_members")
class GroupMemberEntity {
    @Id UUID id;
    @Column(name = "group_order_id", nullable = false) UUID groupOrderId;
    @Column(name = "employee_id", nullable = false) UUID employeeId;
    @Column(name = "joined_at", nullable = false) Instant joinedAt;

    protected GroupMemberEntity() {}

    GroupMemberEntity(UUID groupOrderId, Member m) {
        id = UUID.randomUUID(); this.groupOrderId = groupOrderId; employeeId = m.employeeId(); joinedAt = m.joinedAt();
    }
}

@Entity
@Table(schema = "ordering", name = "group_order_lines")
class GroupLineEntity {
    @Id UUID id;
    @Column(name = "group_order_id", nullable = false) UUID groupOrderId;
    @Column(name = "employee_id", nullable = false) UUID employeeId;
    @Column(name = "item_id", nullable = false) UUID itemId;
    @Column(name = "category_id", nullable = false) UUID categoryId;
    @Column(nullable = false) String name;
    @Column(name = "unit_price", nullable = false) BigDecimal unitPrice;
    @Column(nullable = false) int quantity;
    @Column(name = "option_ids", nullable = false) String optionIds = "";
    String options;

    protected GroupLineEntity() {}

    GroupLineEntity(UUID groupOrderId, Line l) {
        id = UUID.randomUUID(); this.groupOrderId = groupOrderId; employeeId = l.employeeId(); itemId = l.itemId();
        categoryId = l.categoryId(); name = l.name(); unitPrice = l.unitPrice().amount(); quantity = l.quantity();
        optionIds = l.optionIds(); options = l.options();
    }
}

@Entity
@Table(schema = "ordering", name = "group_order_shares")
class GroupShareEntity {
    @Id UUID id;
    @Column(name = "group_order_id", nullable = false) UUID groupOrderId;
    @Column(name = "employee_id", nullable = false) UUID employeeId;
    @Column(name = "items_total", nullable = false) BigDecimal itemsTotal;
    @Column(nullable = false) BigDecimal delivery;
    @Column(name = "company_subsidy", nullable = false) BigDecimal companySubsidy;
    @Column(name = "employee_pays", nullable = false) BigDecimal employeePays;

    protected GroupShareEntity() {}

    GroupShareEntity(UUID groupOrderId, Share s) {
        id = UUID.randomUUID(); this.groupOrderId = groupOrderId; employeeId = s.employeeId(); itemsTotal = s.itemsTotal().amount();
        delivery = s.delivery().amount(); companySubsidy = s.companySubsidy().amount(); employeePays = s.employeePays().amount();
    }
}

interface SpringDataGroupOrderRepository extends JpaRepository<GroupOrderEntity, UUID> {
    Optional<GroupOrderEntity> findByTenantIdAndId(UUID tenantId, UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GroupOrderEntity> findWithLockByTenantIdAndId(UUID tenantId, UUID id);

    Optional<GroupOrderEntity> findByTenantIdAndShareCode(UUID tenantId, String shareCode);
    boolean existsByTenantIdAndShareCode(UUID tenantId, String shareCode);
    List<GroupOrderEntity> findByTenantId(UUID tenantId, Pageable pageable);
    List<GroupOrderEntity> findByTenantIdAndStatus(UUID tenantId, GroupOrderStatus status, Pageable pageable);

    @Query("select g from GroupOrderEntity g where g.status = com.app.ordering.GroupOrderStatus.OPEN and g.closesAt is not null and g.closesAt <= :now")
    List<GroupOrderEntity> findExpiredOpen(@Param("now") Instant now,Pageable pageable);

    @Query("select g from GroupOrderEntity g where g.tenantId = :tenantId and g.id in "
            + "(select m.groupOrderId from GroupMemberEntity m where m.employeeId = :employeeId)")
    List<GroupOrderEntity> findMine(@Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId, Pageable pageable);
}

interface SpringDataGroupMemberRepository extends JpaRepository<GroupMemberEntity, UUID> {
    List<GroupMemberEntity> findAllByGroupOrderIdIn(Collection<UUID> ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from GroupMemberEntity e where e.groupOrderId = :id")
    void deleteAllOf(@Param("id") UUID id);
}

interface SpringDataGroupLineRepository extends JpaRepository<GroupLineEntity, UUID> {
    List<GroupLineEntity> findAllByGroupOrderIdIn(Collection<UUID> ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from GroupLineEntity e where e.groupOrderId = :id")
    void deleteAllOf(@Param("id") UUID id);
}

interface SpringDataGroupShareRepository extends JpaRepository<GroupShareEntity, UUID> {
    List<GroupShareEntity> findAllByGroupOrderIdIn(Collection<UUID> ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from GroupShareEntity e where e.groupOrderId = :id")
    void deleteAllOf(@Param("id") UUID id);
}

@Repository
@org.springframework.transaction.annotation.Transactional
class JpaGroupOrderRepository implements GroupOrderRepository {
    private static final Sort NEWEST = Sort.by(Sort.Direction.DESC, "createdAt");

    private final SpringDataGroupOrderRepository orders;
    private final SpringDataGroupMemberRepository members;
    private final SpringDataGroupLineRepository lines;
    private final SpringDataGroupShareRepository shares;

    JpaGroupOrderRepository(SpringDataGroupOrderRepository orders, SpringDataGroupMemberRepository members,
                            SpringDataGroupLineRepository lines, SpringDataGroupShareRepository shares) {
        this.orders = orders;
        this.members = members;
        this.lines = lines;
        this.shares = shares;
    }

    @Override
    public GroupOrder save(GroupOrder o) {
        GroupOrderEntity entity = orders.findByTenantIdAndId(o.tenantId(), o.id()).orElseGet(GroupOrderEntity::new);
        entity.apply(o.tenantId(), o);
        orders.saveAndFlush(entity);
        // the children are replaced as a whole inside the same transaction
        members.deleteAllOf(o.id());
        lines.deleteAllOf(o.id());
        shares.deleteAllOf(o.id());
        members.saveAll(o.members().stream().map(m -> new GroupMemberEntity(o.id(), m)).toList());
        lines.saveAll(o.lines().stream().map(l -> new GroupLineEntity(o.id(), l)).toList());
        shares.saveAll(o.shares().stream().map(s -> new GroupShareEntity(o.id(), s)).toList());
        return o;
    }

    @Override public Optional<GroupOrder> findById(UUID t, UUID id) { return orders.findByTenantIdAndId(t, id).map(e -> assemble(List.of(e)).get(0)); }
    @Override public Optional<GroupOrder> findByIdForUpdate(UUID t, UUID id) { return orders.findWithLockByTenantIdAndId(t, id).map(e -> assemble(List.of(e)).get(0)); }
    @Override public Optional<GroupOrder> findByShareCode(UUID t, String code) { return orders.findByTenantIdAndShareCode(t, code).map(e -> assemble(List.of(e)).get(0)); }
    @Override public boolean shareCodeExists(UUID t, String code) { return orders.existsByTenantIdAndShareCode(t, code); }

    @Override
    public List<GroupOrder> findByMember(UUID t, UUID employeeId, int page, int size) {
        return assemble(orders.findMine(t, employeeId, PageRequest.of(page, size, NEWEST)));
    }

    @Override
    public List<GroupOrder> findAll(UUID t, GroupOrderStatus status, int page, int size) {
        PageRequest p = PageRequest.of(page, size, NEWEST);
        return assemble(status == null ? orders.findByTenantId(t, p) : orders.findByTenantIdAndStatus(t, status, p));
    }

    @Override
    public List<GroupOrder> findExpiredOpen(java.time.Instant now,int limit) {
        int safeLimit=Math.max(1,Math.min(limit,500));
        return assemble(orders.findExpiredOpen(now,PageRequest.of(0,safeLimit,NEWEST)));
    }

    private List<GroupOrder> assemble(List<GroupOrderEntity> entities) {
        if (entities.isEmpty()) return List.of();
        List<UUID> ids = entities.stream().map(e -> e.id).toList();
        Map<UUID, List<Member>> m = members.findAllByGroupOrderIdIn(ids).stream().sorted((a, b) -> a.joinedAt.compareTo(b.joinedAt))
                .collect(Collectors.groupingBy(e -> e.groupOrderId, Collectors.mapping(e -> new Member(e.employeeId, e.joinedAt), Collectors.toList())));
        Map<UUID, List<Line>> l = lines.findAllByGroupOrderIdIn(ids).stream()
                .collect(Collectors.groupingBy(e -> e.groupOrderId, Collectors.mapping(e -> new Line(e.employeeId, e.itemId, e.categoryId, e.name,
                        Money.of(e.unitPrice, Money.EGP), e.quantity, e.optionIds, e.options), Collectors.toList())));
        Map<UUID, List<Share>> s = shares.findAllByGroupOrderIdIn(ids).stream()
                .collect(Collectors.groupingBy(e -> e.groupOrderId, Collectors.mapping(e -> new Share(e.employeeId, Money.of(e.itemsTotal, Money.EGP),
                        Money.of(e.delivery, Money.EGP), Money.of(e.companySubsidy, Money.EGP), Money.of(e.employeePays, Money.EGP)), Collectors.toList())));
        return entities.stream().map(e -> new GroupOrder(e.id, e.tenantId, e.organizerId, e.vendorId, e.vendorName, e.title, e.shareCode, e.status,
                Money.of(e.deliveryFee, Money.EGP), e.chargeVersion, e.ledgerTransactionId, e.createdAt, e.closesAt, e.confirmedAt, e.confirmedBy,
                m.getOrDefault(e.id, List.of()), l.getOrDefault(e.id, List.of()), s.getOrDefault(e.id, List.of()))).toList();
    }
}
