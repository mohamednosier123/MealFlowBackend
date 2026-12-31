package com.app.ordering.infrastructure;

import com.app.ordering.OrderLineView;
import com.app.ordering.OrderStatus;
import com.app.ordering.PaymentStatus;
import com.app.ordering.domain.Order;
import com.app.ordering.domain.OrderRepository;
import com.app.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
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
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "ordering", name = "orders")
class OrderEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "employee_id", nullable = false) UUID employeeId;
    @Column(name = "vendor_id", nullable = false) UUID vendorId;
    @Column(name = "vendor_name", nullable = false) String vendorName;
    @Enumerated(EnumType.STRING) @Column(nullable = false) OrderStatus status;
    @Enumerated(EnumType.STRING) @Column(name = "payment_status", nullable = false) PaymentStatus paymentStatus;
    @Column(name = "items_total", nullable = false) BigDecimal itemsTotal;
    @Column(name = "delivery_fee", nullable = false) BigDecimal deliveryFee;
    @Column(name = "company_subsidy", nullable = false) BigDecimal companySubsidy;
    @Column(name = "employee_pays", nullable = false) BigDecimal employeePays;
    String note;
    @Column(name = "delivery_latitude") java.math.BigDecimal deliveryLatitude;
    @Column(name = "delivery_longitude") java.math.BigDecimal deliveryLongitude;
    @Column(name = "delivery_label") String deliveryLabel;
    @Column(name = "delivery_note") String deliveryNote;
    @Column(name = "scheduled_for") java.time.Instant scheduledFor;
    @Column(name = "prep_minutes") Integer prepMinutes;
    @Column(name = "idempotency_key") String idempotencyKey;
    @Column(name = "ledger_transaction_id", nullable = false) UUID ledgerTransactionId;
    @Version Long version;
    @Column(name = "created_at", nullable = false) Instant createdAt;
    @Column(name = "delivered_at") Instant deliveredAt;

    protected OrderEntity() {}

    static OrderEntity from(Order o) {
        OrderEntity e = new OrderEntity();
        e.id = o.id(); e.tenantId = o.tenantId(); e.employeeId = o.employeeId(); e.vendorId = o.vendorId(); e.vendorName = o.vendorName();
        e.status = o.status(); e.paymentStatus = o.paymentStatus(); e.itemsTotal = o.itemsTotal().amount(); e.deliveryFee = o.deliveryFee().amount();
        e.companySubsidy = o.companySubsidy().amount(); e.employeePays = o.employeePays().amount(); e.note = o.note();
        e.deliveryLatitude = o.deliveryLatitude(); e.deliveryLongitude = o.deliveryLongitude();
        e.deliveryLabel = o.deliveryLabel(); e.deliveryNote = o.deliveryNote(); e.scheduledFor = o.scheduledFor(); e.prepMinutes = o.prepMinutes();
        e.idempotencyKey = o.idempotencyKey(); e.ledgerTransactionId = o.ledgerTransactionId(); e.createdAt = o.createdAt(); e.deliveredAt=o.deliveredAt();
        return e;
    }

    Order toDomain(List<OrderLineView> lines) {
        return new Order(id, tenantId, employeeId, vendorId, vendorName, status, paymentStatus, lines, money(itemsTotal), money(deliveryFee),
                money(companySubsidy), money(employeePays), note, idempotencyKey, ledgerTransactionId, createdAt, deliveredAt,
                deliveryLatitude, deliveryLongitude, deliveryLabel, deliveryNote, scheduledFor, prepMinutes);
    }

    private static Money money(BigDecimal v) { return Money.of(v, Money.EGP); }
}

@Entity
@Table(schema = "ordering", name = "order_items")
class OrderItemEntity {
    @Id UUID id;
    @Column(name = "order_id", nullable = false) UUID orderId;
    @Column(name = "item_id", nullable = false) UUID itemId;
    @Column(nullable = false) String name;
    @Column(name = "unit_price", nullable = false) BigDecimal unitPrice;
    @Column(nullable = false) int quantity;
    @Column(nullable = false) BigDecimal total;
    String options;
    @Column(name = "option_ids", nullable = false) String optionIds = "";

    protected OrderItemEntity() {}

    static OrderItemEntity from(UUID orderId, OrderLineView l) {
        OrderItemEntity e = new OrderItemEntity();
        e.id = UUID.randomUUID(); e.orderId = orderId; e.itemId = l.itemId(); e.name = l.name();
        e.unitPrice = l.unitPrice().amount(); e.quantity = l.quantity(); e.total = l.total().amount(); e.options = l.options();
        e.optionIds = com.app.ordering.domain.GroupOrder.csv(l.optionIds());
        return e;
    }

    OrderLineView toView() {
        return new OrderLineView(itemId, name, Money.of(unitPrice, Money.EGP), quantity, Money.of(total, Money.EGP), options, com.app.ordering.domain.GroupOrder.idsOf(optionIds));
    }
}

interface SpringDataOrderRepository extends JpaRepository<OrderEntity, UUID> {
    Optional<OrderEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    Optional<OrderEntity> findByTenantIdAndEmployeeIdAndIdempotencyKey(UUID tenantId, UUID employeeId, String key);
    List<OrderEntity> findByTenantIdAndEmployeeId(UUID tenantId, UUID employeeId, org.springframework.data.domain.Pageable pageable);
    List<OrderEntity> findByTenantId(UUID tenantId, org.springframework.data.domain.Pageable pageable);
    List<OrderEntity> findByTenantIdAndStatus(UUID tenantId, OrderStatus status, org.springframework.data.domain.Pageable pageable);
    List<OrderEntity> findByTenantIdAndVendorIdIn(UUID tenantId, Collection<UUID> vendorIds, org.springframework.data.domain.Pageable pageable);
    List<OrderEntity> findByTenantIdAndStatusAndVendorIdIn(UUID tenantId, OrderStatus status, Collection<UUID> vendorIds, org.springframework.data.domain.Pageable pageable);
}

interface SpringDataOrderItemRepository extends JpaRepository<OrderItemEntity, UUID> {
    List<OrderItemEntity> findAllByOrderIdIn(Collection<UUID> orderIds);
}

@Repository
class JpaOrderRepository implements OrderRepository {
    private static final Sort NEWEST = Sort.by(Sort.Direction.DESC, "createdAt");

    private final SpringDataOrderRepository orders;
    private final SpringDataOrderItemRepository items;

    JpaOrderRepository(SpringDataOrderRepository orders, SpringDataOrderItemRepository items) {
        this.orders = orders;
        this.items = items;
    }

    @Override
    public Order save(Order o) {
        Optional<OrderEntity> existing = orders.findByTenantIdAndId(o.tenantId(), o.id());
        if (existing.isPresent()) {            // status, and whatever an edit before the cutoff changed
            OrderEntity e = existing.get();
            e.status = o.status();
            e.paymentStatus = o.paymentStatus();
            e.deliveredAt = o.deliveredAt();
            e.itemsTotal = o.itemsTotal().amount();
            e.deliveryFee = o.deliveryFee().amount();
            e.companySubsidy = o.companySubsidy().amount();
            e.employeePays = o.employeePays().amount();
            e.note = o.note();
            e.scheduledFor = o.scheduledFor();
            e.prepMinutes = o.prepMinutes();
            e.ledgerTransactionId = o.ledgerTransactionId();
            orders.save(e);
            // the lines are the order's content: an edit replaces them, it does not add to them
            items.deleteAll(items.findAllByOrderIdIn(List.of(o.id())));
            items.saveAll(o.lines().stream().map(l -> OrderItemEntity.from(o.id(), l)).toList());
        } else {
            orders.saveAndFlush(OrderEntity.from(o));
            items.saveAll(o.lines().stream().map(l -> OrderItemEntity.from(o.id(), l)).toList());
        }
        return o;
    }

    @Override
    public Optional<Order> findById(UUID tenantId, UUID orderId) {
        return orders.findByTenantIdAndId(tenantId, orderId).map(e -> assemble(List.of(e)).get(0));
    }

    @Override
    public Optional<Order> findByIdempotencyKey(UUID tenantId, UUID employeeId, String key) {
        return orders.findByTenantIdAndEmployeeIdAndIdempotencyKey(tenantId, employeeId, key).map(e -> assemble(List.of(e)).get(0));
    }

    @Override
    public List<Order> findByEmployee(UUID tenantId, UUID employeeId, int page, int size) {
        return assemble(orders.findByTenantIdAndEmployeeId(tenantId, employeeId, PageRequest.of(page, size, NEWEST)));
    }

    @Override
    public List<Order> findAll(UUID tenantId, OrderStatus status, int page, int size) {
        PageRequest p = PageRequest.of(page, size, NEWEST);
        return assemble(status == null ? orders.findByTenantId(tenantId, p) : orders.findByTenantIdAndStatus(tenantId, status, p));
    }

    /** Only the orders of the given vendors: what a vendor manager is allowed to see. */
    @Override
    public List<Order> findAllForVendors(UUID tenantId, OrderStatus status, java.util.Collection<UUID> vendorIds, int page, int size) {
        if (vendorIds.isEmpty()) return List.of();
        PageRequest p = PageRequest.of(page, size, NEWEST);
        return assemble(status == null
                ? orders.findByTenantIdAndVendorIdIn(tenantId, vendorIds, p)
                : orders.findByTenantIdAndStatusAndVendorIdIn(tenantId, status, vendorIds, p));
    }

    private List<Order> assemble(List<OrderEntity> entities) {
        if (entities.isEmpty()) return List.of();
        Map<UUID, List<OrderLineView>> lines = items.findAllByOrderIdIn(entities.stream().map(e -> e.id).toList()).stream()
                .collect(Collectors.groupingBy(i -> i.orderId, Collectors.mapping(OrderItemEntity::toView, Collectors.toList())));
        return entities.stream().map(e -> e.toDomain(lines.getOrDefault(e.id, List.of()))).toList();
    }
}
