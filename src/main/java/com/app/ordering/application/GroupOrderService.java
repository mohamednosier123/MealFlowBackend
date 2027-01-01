package com.app.ordering.application;

import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.costallocation.CostAllocationApi;
import com.app.ledger.LedgerApi;
import com.app.ledger.RemainingAllowance;
import com.app.ledger.TransactionType;
import com.app.ordering.GroupMemberView;
import com.app.ordering.GroupOrderApi;
import com.app.ordering.GroupMessageKind;
import com.app.ordering.GroupMessageView;
import com.app.ordering.GroupOrderChanged;
import com.app.ordering.GroupOrderEvent;
import com.app.ordering.GroupOrderStatus;
import com.app.ordering.GroupOrderSummary;
import com.app.ordering.GroupOrderView;
import com.app.ordering.OrderAction;
import com.app.ordering.OrderLineInput;
import com.app.ordering.OrderLineView;
import com.app.ordering.domain.GroupCosting;
import com.app.ordering.domain.GroupCosting.CartLine;
import com.app.ordering.domain.GroupCosting.MemberCart;
import com.app.ordering.OrderStatus;
import com.app.ordering.domain.GroupMessage;
import com.app.ordering.domain.GroupMessageRepository;
import com.app.ordering.domain.GroupOrder;
import com.app.ordering.domain.GroupOrder.Line;
import com.app.ordering.domain.GroupOrder.Member;
import com.app.ordering.domain.GroupOrder.Share;
import com.app.ordering.domain.GroupOrderRepository;
import com.app.ordering.domain.GroupOrderRules;
import com.app.ordering.domain.Order;
import com.app.ordering.domain.OrderRepository;
import com.app.pricing.EmployeeLimits;
import com.app.pricing.PricingApi;
import com.app.pricing.QuoteLine;
import com.app.pricing.QuoteRequest;
import com.app.pricing.ServiceType;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.shared.NotFoundException;
import com.app.vendor.PricedItem;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorView;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every change takes a database lock on the shared order first, so two people editing at the same moment are applied one after
 * the other. After confirmation, every change re-prices the whole order and replaces its ledger charge (reversal + new charge)
 * inside the same transaction: the wallets always match the order, and a failure leaves nothing half done.
 */
@Service
@Transactional
class GroupOrderService implements GroupOrderApi {

    private static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int MAX_QUANTITY = 50;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GroupOrderRepository orders;
    private final VendorApi vendors;
    private final com.app.vendor.ModifierApi modifiers;
    private final PricingApi pricing;
    private final CostAllocationApi allocation;
    private final LedgerApi ledger;
    private final CompanyApi company;
    private final GroupMessageRepository messages;
    private final OrderRepository individualOrders;
    private final ApplicationEventPublisher events;
    private final ZoneId zone;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    GroupOrderService(GroupOrderRepository orders, VendorApi vendors, com.app.vendor.ModifierApi modifiers, PricingApi pricing, CostAllocationApi allocation, LedgerApi ledger,
                      CompanyApi company, GroupMessageRepository messages, OrderRepository individualOrders, ApplicationEventPublisher events,
                      org.springframework.jdbc.core.JdbcTemplate db, @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.orders = orders;
        this.vendors = vendors;
        this.modifiers = modifiers;
        this.pricing = pricing;
        this.allocation = allocation;
        this.ledger = ledger;
        this.company = company;
        this.messages = messages;
        this.individualOrders = individualOrders;
        this.events = events;
        this.db = db;
        this.zone = ZoneId.of(zone);
    }

    @Override
    public GroupOrderView create(UUID tenantId, UUID organizerId, UUID vendorId, String title,Instant closesAt) {
        EmployeeView organizer = employee(tenantId, organizerId);
        VendorView vendor = vendors.findVendor(tenantId, vendorId).orElseThrow(() -> new NotFoundException("Vendor not found"));
        if (!vendor.active()) throw new ConflictException("VENDOR_INACTIVE: " + vendor.name() + " is not taking orders");
        if(closesAt!=null && (!closesAt.isAfter(Instant.now()) || closesAt.isAfter(Instant.now().plus(java.time.Duration.ofDays(30)))))
            throw new DomainException("Group-order deadline must be in the future and within 30 days");
        String name = title == null || title.isBlank() ? vendor.name() + " - " + organizer.fullName() : title.trim();
        GroupOrder order = new GroupOrder(UUID.randomUUID(), tenantId, organizerId, vendor.id(), vendor.name(),
                name.length() > 120 ? name.substring(0, 120) : name, newCode(tenantId), GroupOrderStatus.OPEN, vendor.deliveryFee(), 0, null,
                Instant.now(), closesAt, null, null, List.of(new Member(organizerId, Instant.now())), List.of(), List.of());
        GroupOrder saved = orders.save(order);
        audit(tenantId, organizerId, "GROUP_ORDER_CREATED", saved.id(),
                "{\"vendor\":\"" + vendor.name().replace("\"", "'") + "\"}");
        return view(tenantId, saved);
    }

    @Override
    public GroupOrderView shareOrder(UUID tenantId, UUID employeeId, UUID orderId) {
        Order single = individualOrders.findById(tenantId, orderId).orElseThrow(() -> new NotFoundException("Order not found"));
        if (!single.employeeId().equals(employeeId)) throw new NotFoundException("Order not found");
        if (single.status() != OrderStatus.SUBMITTED && single.status() != OrderStatus.ACCEPTED && single.status() != OrderStatus.PREPARING) {
            throw new ConflictException("ORDER_NOT_SHAREABLE: the order is " + single.status() + ", it can only be shared until the kitchen has finished");
        }
        // 1. the individual order and its charge make way for the shared one
        ledger.reverse(tenantId, single.ledgerTransactionId(), TransactionType.CORRECTION, employeeId, "share-" + orderId);
        individualOrders.save(single.withStatus(OrderStatus.SHARED));

        // 2. a shared order with the same items, vendor and status; its charge is posted by the re-pricing below
        Map<UUID, UUID> categories = new HashMap<>();
        for (PricedItem p : vendors.priceItems(tenantId, single.vendorId(), single.lines().stream().map(OrderLineView::itemId).collect(java.util.stream.Collectors.toSet()))) {
            categories.put(p.itemId(), p.categoryId());
        }
        List<Line> lines = single.lines().stream()
                .map(l -> new Line(employeeId, l.itemId(), categories.get(l.itemId()), l.name(), l.unitPrice(), l.quantity(), GroupOrder.csv(l.optionIds()), l.options())).toList();
        Instant now = Instant.now();
        GroupOrder shared = new GroupOrder(UUID.randomUUID(), tenantId, employeeId, single.vendorId(), single.vendorName(),
                single.vendorName() + " - " + name(tenantId, employeeId), newCode(tenantId), GroupOrderStatus.valueOf(single.status().name()), single.deliveryFee(),
                0, null, now, null, single.createdAt(), employeeId, List.of(new Member(employeeId, now)), lines, List.of());
        GroupOrder saved = save(tenantId, reprice(tenantId, shared, employeeId));
        note(saved, GroupMessageKind.CONFIRMED, employeeId, null, saved.status().name());
        event(tenantId, saved, GroupOrderEvent.Type.ITEMS_CHANGED, employeeId, List.of(), true, summary(saved));   // the vendor learns the order is now shared
        return view(tenantId, saved);
    }

    @Override
    public GroupOrderView join(UUID tenantId, UUID employeeId, String shareCode) {
        GroupOrder found = orders.findByShareCode(tenantId, shareCode == null ? "" : shareCode.trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new NotFoundException("No shared order has this code"));
        GroupOrder order = locked(tenantId, found.id());
        boolean alreadyIn = order.isMember(employeeId);
        GroupOrder joined = addMember(tenantId, order, employeeId);
        if (!alreadyIn) {
            note(joined, GroupMessageKind.JOINED, employeeId, null, null);
            event(tenantId, joined, GroupOrderEvent.Type.JOINED, employeeId, others(joined, employeeId), false, null);
        }
        return view(tenantId, joined);
    }

    @Override
    public GroupOrderView invite(UUID tenantId, UUID actorId, UUID groupOrderId, UUID employeeId) {
        GroupOrder order = locked(tenantId, groupOrderId);
        requireMember(order, actorId);
        boolean alreadyIn = order.isMember(employeeId);
        GroupOrder invited = addMember(tenantId, order, employeeId);
        if (!alreadyIn) {
            note(invited, GroupMessageKind.INVITED, actorId, name(tenantId, employeeId), null);
            event(tenantId, invited, GroupOrderEvent.Type.INVITED, actorId, List.of(employeeId), false, null);
        }
        return view(tenantId, invited);
    }

    @Override
    public GroupOrderView setMyItems(UUID tenantId, UUID employeeId, UUID groupOrderId, List<OrderLineInput> items) {
        GroupOrder order = locked(tenantId, groupOrderId);
        requireMember(order, employeeId);
        Map<UUID, OrderLineInput> inputs = new LinkedHashMap<>();
        Map<UUID, Integer> requested = quantities(items, inputs);
        Map<UUID, Integer> current = order.quantitiesOf(employeeId);
        ensureBeforeDeadline(order);
        GroupOrderRules.checkEdit(order.status(), current, requested);

        // Items that are new or increased must exist, be available and be priced by the catalog, never by the client.
        Set<UUID> needCatalog = new HashSet<>();
        requested.forEach((key, qty) -> { if (qty > current.getOrDefault(key, 0)) needCatalog.add(inputs.get(key).itemId()); });
        Map<UUID, PricedItem> priced = new HashMap<>();
        if (!needCatalog.isEmpty()) {
            for (PricedItem p : vendors.priceItems(tenantId, order.vendorId(), needCatalog)) {
                if (!p.available()) throw new ConflictException("ITEM_UNAVAILABLE: " + p.name());
                priced.put(p.itemId(), p);
            }
        }

        Map<UUID, Line> mineBefore = new HashMap<>();
        for (Line l : order.lines()) if (l.employeeId().equals(employeeId)) mineBefore.put(l.key(), l);
        List<Line> lines = new ArrayList<>(order.lines().stream().filter(l -> !l.employeeId().equals(employeeId)).toList());
        for (Map.Entry<UUID, Integer> e : requested.entrySet()) {
            Line old = mineBefore.get(e.getKey());
            if (old != null) {
                lines.add(old.withQuantity(e.getValue()));
            } else {
                OrderLineInput in = inputs.get(e.getKey());
                PricedItem p = priced.get(in.itemId());
                // sizes and add-ons are validated and priced here from the catalog, never taken from the client
                com.app.vendor.ModifierApi.Resolved chosen = modifiers.resolve(tenantId, p.itemId(), in.optionIds());
                lines.add(new Line(employeeId, p.itemId(), p.categoryId(), p.name(), p.price().plus(chosen.priceDelta()), e.getValue(),
                        GroupOrder.csv(chosen.optionIds()), chosen.summary().isBlank() ? null : chosen.summary()));
            }
        }

        GroupOrder changed = order.withLines(lines);
        if (changed.status() != GroupOrderStatus.OPEN && changed.totalQuantity() == 0) {
            throw new DomainException("ORDER_EMPTY: an order sent to the vendor cannot be emptied, cancel it instead");
        }
        GroupOrder saved = save(tenantId, reprice(tenantId, changed, employeeId));
        String change = describe(current, requested, order.lines(), lines);
        if (!change.isEmpty()) {
            note(saved, GroupMessageKind.ITEMS_CHANGED, employeeId, change, null);
            // the vendor is told about changes only once the order is with them
            event(tenantId, saved, GroupOrderEvent.Type.ITEMS_CHANGED, employeeId, others(saved, employeeId), saved.status() != GroupOrderStatus.OPEN, change);
        }
        return view(tenantId, saved);
    }

    @Override
    public GroupOrderView confirm(UUID tenantId, UUID employeeId, UUID groupOrderId) {
        GroupOrder order = locked(tenantId, groupOrderId);
        requireMember(order, employeeId);
        ensureBeforeDeadline(order);
        if (!GroupOrderRules.canConfirm(order.status())) throw new ConflictException("ORDER_ALREADY_CONFIRMED: this order was already sent to the vendor");
        if (order.totalQuantity() == 0) throw new DomainException("ORDER_EMPTY: add at least one item before confirming");
        GroupOrder confirmed = order.confirmed(Instant.now(), employeeId);
        GroupOrder saved = save(tenantId, reprice(tenantId, confirmed, employeeId));
        note(saved, GroupMessageKind.CONFIRMED, employeeId, null, saved.status().name());
        audit(tenantId, employeeId, "GROUP_ORDER_CONFIRMED", saved.id(),
                "{\"members\":" + saved.members().size() + ",\"items\":" + saved.totalQuantity() + "}");
        event(tenantId, saved, GroupOrderEvent.Type.CONFIRMED, employeeId, others(saved, employeeId), true, summary(saved));
        return view(tenantId, saved);
    }

    @Override
    public GroupOrderView cancel(UUID tenantId, UUID employeeId, UUID groupOrderId) {
        GroupOrder order = locked(tenantId, groupOrderId);
        if (!order.organizerId().equals(employeeId)) throw new DomainException("Only the person who started the order can cancel it");
        if (!GroupOrderRules.canOrganizerCancel(order.status())) throw new DomainException("ORDER_NOT_CANCELLABLE: the order is " + order.status());
        GroupOrder saved = save(tenantId, releaseMoney(tenantId, order, employeeId).withStatus(GroupOrderStatus.CANCELLED));
        note(saved, GroupMessageKind.CANCELLED, employeeId, null, saved.status().name());
        audit(tenantId, employeeId, "GROUP_ORDER_CANCELLED", saved.id(),
                "{\"items\":" + saved.totalQuantity() + ",\"by\":\"organizer\"}");
        event(tenantId, saved, GroupOrderEvent.Type.STATUS, employeeId, others(saved, employeeId), false, null);
        return view(tenantId, saved);
    }

    @Override
    public GroupOrderView leave(UUID tenantId, UUID employeeId, UUID groupOrderId) {
        GroupOrder order = locked(tenantId, groupOrderId);
        if (!order.isMember(employeeId)) throw new NotFoundException("Shared order not found");
        // The person who started it cancels the whole order; anyone else takes their own items and goes.
        if (order.organizerId().equals(employeeId)) return cancel(tenantId, employeeId, groupOrderId);
        if (!GroupOrderRules.canReduceItems(order.status()))
            throw new ConflictException("ORDER_ALREADY_CONFIRMED: the order was already sent to the vendor");
        List<GroupOrder.Member> members = order.members().stream().filter(m -> !m.employeeId().equals(employeeId)).toList();
        List<GroupOrder.Line> lines = order.lines().stream().filter(l -> !l.employeeId().equals(employeeId)).toList();
        GroupOrder saved = save(tenantId, reprice(tenantId, order.withMembers(members).withLines(lines), employeeId));
        note(saved, GroupMessageKind.ITEMS_CHANGED, employeeId, null, "LEFT");
        event(tenantId, saved, GroupOrderEvent.Type.STATUS, employeeId, others(saved, employeeId), false, null);
        return view(tenantId, saved);
    }

    @Override
    public GroupOrderView transition(UUID tenantId, UUID groupOrderId, OrderAction action, UUID actorEmployeeId) {
        GroupOrder order = locked(tenantId, groupOrderId);
        GroupOrderStatus next = GroupOrderRules.staffTransition(order.status(), action);
        GroupOrder updated = GroupOrderRules.releasesMoney(next) ? releaseMoney(tenantId, order, actorEmployeeId) : order;
        GroupOrder saved = save(tenantId, updated.withStatus(next));
        note(saved, GroupMessageKind.STATUS, actorEmployeeId, null, next.name());
        audit(tenantId, actorEmployeeId, "GROUP_ORDER_" + next.name(), saved.id(),
                "{\"from\":\"" + order.status() + "\",\"to\":\"" + next + "\"}");
        event(tenantId, saved, GroupOrderEvent.Type.STATUS, actorEmployeeId, saved.members().stream().map(Member::employeeId).toList(), false, null);
        return view(tenantId, saved);
    }

    /** One audit row per money event, written here so a scheduled or staff path records it too. */
    private void audit(UUID tenantId, UUID actorId, String action, UUID groupOrderId, String json) {
        db.update("insert into audit_log(id,tenant_id,actor_id,action,resource_type,resource_id,details) values(?,?,?,?,?,?,cast(? as jsonb))",
                UUID.randomUUID(), tenantId, actorId, action, "GROUP_ORDER", groupOrderId.toString(), json == null || json.isBlank() ? "{}" : json);
    }

    @Override
    @Transactional(readOnly = true)
    public List<GroupMessageView> messages(UUID tenantId, UUID employeeId, UUID groupOrderId, Instant after) {
        GroupOrder order = orders.findById(tenantId, groupOrderId).orElseThrow(() -> new NotFoundException("Shared order not found"));
        requireMember(order, employeeId);
        Map<UUID, String> names = new HashMap<>();
        return this.messages.find(tenantId, groupOrderId, after, 300).stream()
                .map(m -> new GroupMessageView(m.id(), m.kind(), m.senderId(),
                        m.senderId() == null ? "" : names.computeIfAbsent(m.senderId(), id -> name(tenantId, id)), m.text(), m.payload(), m.status(), m.createdAt()))
                .toList();
    }

    @Override
    public GroupMessageView sendMessage(UUID tenantId, UUID employeeId, UUID groupOrderId, String text) {
        GroupOrder order = orders.findById(tenantId, groupOrderId).orElseThrow(() -> new NotFoundException("Shared order not found"));
        requireMember(order, employeeId);
        String clean = text == null ? "" : text.trim();
        if (clean.isEmpty()) throw new DomainException("A message cannot be empty");
        if (clean.length() > 500) clean = clean.substring(0, 500);
        GroupMessage m = this.messages.save(new GroupMessage(UUID.randomUUID(), tenantId, groupOrderId, GroupMessageKind.TEXT, employeeId, clean, null, null, Instant.now()));
        event(tenantId, order, GroupOrderEvent.Type.MESSAGE, employeeId, others(order, employeeId), false, clean);
        return new GroupMessageView(m.id(), m.kind(), employeeId, name(tenantId, employeeId), m.text(), null, null, m.createdAt());
    }

    @Override
    public void nudge(UUID tenantId, UUID employeeId, UUID groupOrderId) {
        GroupOrder order = orders.findById(tenantId, groupOrderId).orElseThrow(() -> new NotFoundException("Shared order not found"));
        requireMember(order, employeeId);
        ensureBeforeDeadline(order);
        if (!GroupOrderRules.canAddItems(order.status())) throw new ConflictException("GROUP_CLOSED: the kitchen has finished, nothing can be added now");
        List<UUID> quiet = order.members().stream().map(Member::employeeId)
                .filter(id -> !id.equals(employeeId) && order.quantitiesOf(id).isEmpty()).toList();
        if (quiet.isEmpty()) throw new ConflictException("NOBODY_TO_ASK: everyone has already added their items");
        note(order, GroupMessageKind.NUDGE, employeeId, null, null);
        event(tenantId, order, GroupOrderEvent.Type.NUDGE, employeeId, quiet, false, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<GroupOrderView> find(UUID tenantId, UUID groupOrderId) {
        return orders.findById(tenantId, groupOrderId).map(o -> view(tenantId, o));
    }

    @Override
    @Transactional(readOnly = true)
    public List<GroupOrderSummary> mine(UUID tenantId, UUID employeeId, int page, int size) {
        return orders.findByMember(tenantId, employeeId, page, size).stream().map(o -> {
            Money mine = o.shares().stream().filter(s -> s.employeeId().equals(employeeId)).map(Share::employeePays).findFirst().orElse(Money.zero(Money.EGP));
            Money zero = Money.zero(Money.EGP), items = zero, subsidy = zero, pay = zero;
            for (Share sh : o.shares()) { items = items.plus(sh.itemsTotal()); subsidy = subsidy.plus(sh.companySubsidy()); pay = pay.plus(sh.employeePays()); }
            return new GroupOrderSummary(o.id(), o.title(), o.vendorName(), o.status(), name(tenantId, o.organizerId()), o.members().size(),
                    o.totalQuantity(), mine, o.createdAt(),o.closesAt(), items, subsidy, pay);
        }).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<GroupOrderView> forStaff(UUID tenantId, GroupOrderStatus status, int page, int size) {
        return orders.findAll(tenantId, status, page, size).stream().map(o -> view(tenantId, o)).toList();
    }

    // ------------------------------------------------------------------ pricing and money

    /** Re-prices the whole order and, once confirmed, replaces its ledger charge so wallets always match. */
    private GroupOrder reprice(UUID tenantId, GroupOrder order, UUID actorId) {
        // The organizer pays the vendor the whole bill, so the company owes them that bill. Each member's share is
        // charged to their own wallet — the allowance covers part of it and the rest is theirs to pay — which is what
        // makes the ledger add up to the order instead of leaving the food paid by nobody.
        boolean charged = order.status() != GroupOrderStatus.OPEN;
        if (charged && order.ledgerTransactionId() != null) {
            ledger.reverse(tenantId, order.ledgerTransactionId(), TransactionType.CORRECTION, actorId, "grp-" + order.id() + "-rev" + order.chargeVersion());
        }

        ZonedDateTime now = ZonedDateTime.now(zone);
        Map<UUID, List<CartLine>> byEmployee = new LinkedHashMap<>();
        for (Member m : order.members()) byEmployee.put(m.employeeId(), new ArrayList<>());
        for (Line l : order.lines()) byEmployee.computeIfAbsent(l.employeeId(), k -> new ArrayList<>())
                .add(new CartLine(l.itemId(), l.categoryId(), l.name(), l.unitPrice(), l.quantity(), l.optionIds(), l.options()));
        List<MemberCart> carts = byEmployee.entrySet().stream().map(e -> new MemberCart(e.getKey(), e.getValue())).toList();

        GroupCosting.Result result = GroupCosting.compute(Money.EGP, order.deliveryFee(), carts,
                (cart, items, delivery) -> subsidyFor(tenantId, order.vendorId(), cart, delivery, now), allocation::allocate);

        List<Share> shares = result.shares().stream()
                .map(p -> new Share(p.participantId(), p.itemsTotal(), p.delivery(), p.companySubsidy(), p.employeePays())).toList();
        int version = order.chargeVersion();
        UUID transactionId = null;
        if (charged) {
            version++;
            java.util.Map<UUID, Money> allowanceByMember = new java.util.LinkedHashMap<>();
            java.util.Map<UUID, Money> cashByMember = new java.util.LinkedHashMap<>();
            Money total = Money.zero(Money.EGP);
            for (Share sh : shares) {
                allowanceByMember.put(sh.employeeId(), sh.companySubsidy());
                cashByMember.put(sh.employeeId(), sh.employeePays());
                total = total.plus(sh.itemsTotal()).plus(sh.delivery());
            }
            if (total.isPositive()) {
                // Who is out of pocket until the money lands: the organizer in cash, the company when deferred.
                boolean cash = "CASH".equals(db.query("select payment_mode from ordering.group_orders where tenant_id=? and id=?",
                        (rs, n) -> rs.getString(1), tenantId, order.id()).stream().findFirst().orElse("DEFERRED"));
                transactionId = ledger.postGroupOrderCharge(tenantId, order.id(), order.organizerId(), total, cashByMember,
                        allowanceByMember, cash, actorId, "grp-" + order.id() + "-v" + version).transactionId();
            }
        }
        return order.withShares(shares).withCharge(version, transactionId);
    }

    private Money subsidyFor(UUID tenantId, UUID vendorId, MemberCart cart, Money deliveryShare, ZonedDateTime now) {
        EmployeeView employee = company.findEmployee(tenantId, cart.employeeId()).orElse(null);
        RemainingAllowance remaining = ledger.remainingAllowance(tenantId, cart.employeeId(), now);
        List<QuoteLine> lines = cart.lines().stream().map(l -> new QuoteLine(l.itemId().toString(), ServiceType.EXTERNAL_ORDER,
                l.itemId().toString(), l.categoryId().toString(), vendorId.toString(), l.total())).toList();
        return pricing.quote(tenantId, new QuoteRequest(Money.EGP,
                employee == null || employee.departmentId() == null ? null : employee.departmentId().toString(), now, lines, deliveryShare,
                new EmployeeLimits(remaining.perOrderCap(), remaining.daily(), remaining.monthly()))).totalSubsidy();
    }

    /** Rejection or cancellation: the charge is reversed and nobody owes anything for this order. */
    private GroupOrder releaseMoney(UUID tenantId, GroupOrder order, UUID actorId) {
        if (order.ledgerTransactionId() != null) {
            ledger.reverse(tenantId, order.ledgerTransactionId(), TransactionType.CANCELLATION_ADJUSTMENT, actorId, "grp-" + order.id() + "-release");
        }
        return order.withShares(List.of()).withCharge(order.chargeVersion(), null);
    }

    // ------------------------------------------------------------------ helpers

    private GroupOrder addMember(UUID tenantId, GroupOrder order, UUID employeeId) {
        ensureBeforeDeadline(order);
        if (!GroupOrderRules.canJoin(order.status())) throw new ConflictException("GROUP_CLOSED: the kitchen has finished, nobody can join now");
        if (order.isMember(employeeId)) return order;
        employee(tenantId, employeeId);
        List<Member> members = new ArrayList<>(order.members());
        members.add(new Member(employeeId, Instant.now()));
        return save(tenantId, order.withMembers(members));
    }

    private void note(GroupOrder o, GroupMessageKind kind, UUID actorId, String payload, String status) {
        messages.save(new GroupMessage(UUID.randomUUID(), o.tenantId(), o.id(), kind, actorId, null, payload, status, Instant.now()));
    }

    private void event(UUID tenantId, GroupOrder o, GroupOrderEvent.Type type, UUID actorId, List<UUID> recipients, boolean notifyVendors, String detail) {
        events.publishEvent(new GroupOrderEvent(tenantId, o.id(), type, actorId, name(tenantId, actorId), o.title(), o.vendorName(), o.status(),
                recipients, notifyVendors, detail));
    }

    private static List<UUID> others(GroupOrder o, UUID except) {
        return o.members().stream().map(Member::employeeId).filter(id -> !id.equals(except)).toList();
    }

    /** "1× Foul, 3× Falafel": what the vendor prepares, for notifications. */
    private static String summary(GroupOrder o) {
        return GroupCosting.consolidate(o.lines().stream().map(l -> new CartLine(l.itemId(), l.categoryId(), l.name(), l.unitPrice(), l.quantity(), l.optionIds(), l.options())).toList())
                .stream().map(l -> l.quantity() + "× " + l.name()).collect(java.util.stream.Collectors.joining(", "));
    }

    /** What changed in one person's list: "+1× Potato, -1× Falafel". */
    private static String display(Line l) { return l.options() == null ? l.name() : l.name() + " (" + l.options() + ")"; }

    private static String describe(Map<UUID, Integer> before, Map<UUID, Integer> after, List<Line> oldLines, List<Line> newLines) {
        Map<UUID, String> names = new HashMap<>();
        for (Line l : oldLines) names.put(l.key(), display(l));
        for (Line l : newLines) names.put(l.key(), display(l));
        Set<UUID> ids = new java.util.TreeSet<>(Comparator.<UUID, String>comparing(id -> names.getOrDefault(id, id.toString())).thenComparing(UUID::toString));
        ids.addAll(before.keySet());
        ids.addAll(after.keySet());
        List<String> parts = new ArrayList<>();
        for (UUID id : ids) {
            int delta = after.getOrDefault(id, 0) - before.getOrDefault(id, 0);
            if (delta != 0) parts.add((delta > 0 ? "+" : "") + delta + "× " + names.getOrDefault(id, "?"));
        }
        return String.join(", ", parts);
    }

    private static void ensureBeforeDeadline(GroupOrder order){
        if(order.closesAt()!=null&&!order.closesAt().isAfter(Instant.now()))
            throw new ConflictException("GROUP_DEADLINE_PASSED: this shared order is no longer accepting changes");
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString="${app.group-orders.deadline-poll-ms:15000}")
    public void expireOpenOrders(){
        Instant now=Instant.now();
        for(GroupOrder candidate:orders.findExpiredOpen(now,50)){
            GroupOrder current=orders.findByIdForUpdate(candidate.tenantId(),candidate.id()).orElse(null);
            if(current==null||current.status()!=GroupOrderStatus.OPEN||current.closesAt()==null||current.closesAt().isAfter(now)) continue;
            GroupOrder expired=save(current.tenantId(),current.withStatus(GroupOrderStatus.CANCELLED));
            note(expired,GroupMessageKind.CANCELLED,expired.organizerId(),"Deadline reached",expired.status().name());
            event(expired.tenantId(),expired,GroupOrderEvent.Type.STATUS,expired.organizerId(),
                expired.members().stream().map(Member::employeeId).toList(),false,"The shared order deadline has passed");
        }
    }

    private GroupOrder save(UUID tenantId, GroupOrder order) {
        GroupOrder saved = orders.save(order);
        events.publishEvent(new GroupOrderChanged(tenantId, saved.id(), saved.status(), saved.members().stream().map(Member::employeeId).toList()));
        return saved;
    }

    private GroupOrder locked(UUID tenantId, UUID id) {
        return orders.findByIdForUpdate(tenantId, id).orElseThrow(() -> new NotFoundException("Shared order not found"));
    }

    private static void requireMember(GroupOrder order, UUID employeeId) {
        if (!order.isMember(employeeId)) throw new NotFoundException("Shared order not found");
    }

    private EmployeeView employee(UUID tenantId, UUID employeeId) {
        return company.findEmployee(tenantId, employeeId).orElseThrow(() -> new NotFoundException("Employee not found"));
    }

    private String name(UUID tenantId, UUID employeeId) {
        return company.findEmployee(tenantId, employeeId).map(EmployeeView::fullName).orElse("");
    }

    /** Quantities per line key (item, or item with its options); inputs remembers what was asked for under each key. */
    private static Map<UUID, Integer> quantities(List<OrderLineInput> items, Map<UUID, OrderLineInput> inputs) {
        Map<UUID, Integer> merged = new LinkedHashMap<>();
        if (items != null) {
            for (OrderLineInput i : items) {
                if (i.itemId() == null || i.quantity() < 0 || i.quantity() > MAX_QUANTITY) {
                    throw new DomainException("Each quantity must be between 0 and " + MAX_QUANTITY);
                }
                UUID key = GroupOrder.lineKey(i.itemId(), GroupOrder.csv(i.optionIds()));
                inputs.putIfAbsent(key, i);
                merged.merge(key, i.quantity(), Integer::sum);
            }
        }
        merged.values().removeIf(q -> q <= 0);
        return merged;
    }

    private String newCode(UUID tenantId) {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 6; i++) b.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
            if (!orders.shareCodeExists(tenantId, b.toString())) return b.toString();
        }
        throw new ConflictException("Could not create a share code, try again");
    }

    private GroupOrderView view(UUID tenantId, GroupOrder o) {
        Map<UUID, Share> shareOf = new HashMap<>();
        for (Share s : o.shares()) shareOf.put(s.employeeId(), s);
        Map<UUID, Object[]> paidOf = new HashMap<>();
        db.query("select employee_id, paid_to_owner_at, paid_to_owner_amount from ordering.group_order_members where group_order_id=?",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class),
                        rs.getObject(2, java.time.OffsetDateTime.class) == null ? null : rs.getObject(2, java.time.OffsetDateTime.class).toInstant(),
                        rs.getBigDecimal(3)}, o.id())
                .forEach(r -> paidOf.put((UUID) r[0], new Object[]{r[1], r[2]}));
        Money zero = Money.zero(Money.EGP);
        List<GroupMemberView> members = new ArrayList<>();
        for (Member m : o.members()) {
            List<OrderLineView> lines = o.lines().stream().filter(l -> l.employeeId().equals(m.employeeId()))
                    .map(l -> new OrderLineView(l.itemId(), l.name(), l.unitPrice(), l.quantity(),
                            l.unitPrice().times(java.math.BigDecimal.valueOf(l.quantity())), l.options(), GroupOrder.idsOf(l.optionIds()))).toList();
            Share s = shareOf.get(m.employeeId());
            Money pays = s == null ? zero : s.employeePays();
            Object[] paid = paidOf.get(m.employeeId());
            java.time.Instant paidAt = paid == null ? null : (java.time.Instant) paid[0];
            Money paidAmount = paid == null || paid[1] == null ? zero : Money.of((java.math.BigDecimal) paid[1], Money.EGP);
            // what is still in the member's hand: their share minus what they already handed the organizer
            Money due = pays.minus(paidAmount);
            if (due.amount().signum() < 0) due = zero;
            members.add(new GroupMemberView(m.employeeId(), name(tenantId, m.employeeId()), lines,
                    s == null ? zero : s.itemsTotal(), s == null ? zero : s.delivery(), s == null ? zero : s.companySubsidy(),
                    pays, s == null ? zero : s.companySubsidy(), due, paidAt, paidAmount));
        }
        List<CartLine> all = o.lines().stream().map(l -> new CartLine(l.itemId(), l.categoryId(), l.name(), l.unitPrice(), l.quantity(), l.optionIds(), l.options())).toList();
        Money items = zero, subsidy = zero, pay = zero;
        for (Share s : o.shares()) { items = items.plus(s.itemsTotal()); subsidy = subsidy.plus(s.companySubsidy()); pay = pay.plus(s.employeePays()); }
        boolean deadlineOpen=o.closesAt()==null||o.closesAt().isAfter(Instant.now());
        // How it is paid belongs to the shared order, so the screen reads it with the order instead of asking a second endpoint.
        String paymentMode=db.query("select payment_mode from ordering.group_orders where tenant_id=? and id=?",
                (rs,n)->rs.getString(1),tenantId,o.id()).stream().findFirst().orElse("DEFERRED");
        return new GroupOrderView(o.id(), o.title(), o.shareCode(), o.organizerId(), name(tenantId, o.organizerId()), o.vendorId(), o.vendorName(),
                o.status(), deadlineOpen&&GroupOrderRules.canAddItems(o.status()), deadlineOpen&&GroupOrderRules.canReduceItems(o.status()), o.deliveryFee(),
                GroupCosting.consolidate(all), members, items, subsidy, pay, o.createdAt(),o.closesAt(), o.confirmedAt(), paymentMode);
    }

    /**
     * The organizer says a member handed over their share. Recorded once: a second press keeps the first time and
     * amount, so nobody can collect the same money twice by tapping twice.
     */
    @Override
    @Transactional
    public GroupOrderView markPaidToOwner(UUID tenantId, UUID actorId, UUID groupOrderId, UUID memberEmployeeId) {
        GroupOrder order = orders.findById(tenantId, groupOrderId).orElseThrow(() -> new NotFoundException("Shared order not found"));
        if (!order.organizerId().equals(actorId)) throw new ConflictException("ONLY_ORGANIZER: only the organizer confirms who paid them");
        Money due = order.shares().stream().filter(s -> s.employeeId().equals(memberEmployeeId))
                .map(Share::employeePays).findFirst().orElseThrow(() -> new NotFoundException("That person is not in this shared order"));
        db.update("""
                update ordering.group_order_members
                   set paid_to_owner_at = coalesce(paid_to_owner_at, now()),
                       paid_to_owner_amount = coalesce(paid_to_owner_amount, ?)
                 where group_order_id = ? and employee_id = ?
                """, due.amount(), groupOrderId, memberEmployeeId);
        return view(tenantId, orders.findById(tenantId, groupOrderId).orElseThrow());
    }
}
