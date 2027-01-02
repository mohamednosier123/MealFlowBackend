package com.app.ordering.application;

import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.costallocation.AllocationRequest;
import com.app.costallocation.AllocationResult;
import com.app.costallocation.AllocationRule;
import com.app.costallocation.CostAllocationApi;
import com.app.costallocation.Participant;
import com.app.costallocation.ParticipantAllocation;
import com.app.costallocation.SharedAmount;
import com.app.ledger.LedgerApi;
import com.app.ledger.PostedTransaction;
import com.app.ledger.RemainingAllowance;
import com.app.ledger.TransactionType;
import com.app.ordering.OrderAction;
import com.app.ordering.OrderLineInput;
import com.app.ordering.OrderLineView;
import com.app.ordering.OrderStatus;
import com.app.ordering.OrderQuoteView;
import com.app.ordering.OrderStatusChanged;
import com.app.ordering.OrderHistoryView;
import com.app.ordering.OrderView;
import com.app.ordering.OrderingApi;
import com.app.ordering.PaymentStatus;
import com.app.ordering.PlaceOrderCommand;
import com.app.ordering.domain.Actor;
import com.app.ordering.domain.Order;
import com.app.ordering.domain.OrderRepository;
import com.app.ordering.domain.OrderStateMachine;
import com.app.pricing.EmployeeLimits;
import com.app.pricing.PricingApi;
import com.app.pricing.Quote;
import com.app.pricing.QuoteLine;
import com.app.pricing.QuoteRequest;
import com.app.pricing.ServiceType;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.shared.NotFoundException;
import com.app.vendor.ModifierApi;
import com.app.vendor.PricedItem;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorView;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Place order = price from the catalog, quote the subsidy, allocate, post to the ledger and save, all in one transaction.
 * If any step fails nothing is kept: no order without its charge and no charge without its order.
 */
@Service
@Transactional
class OrderingService implements OrderingApi {

    private static final int MAX_LINES = 40;
    private static final int MAX_QUANTITY = 50;

    private final OrderRepository orders;
    private final VendorApi vendors;
    private final ModifierApi modifiers;
    private final PricingApi pricing;
    private final CostAllocationApi allocation;
    private final LedgerApi ledger;
    private final CompanyApi company;
    private final com.app.ledger.application.PaymentModeService paymentModes;
    private final com.app.vendor.application.ItemSubsidyService itemSubsidies;
    private final ApplicationEventPublisher events;
    private final ZoneId zone;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    OrderingService(OrderRepository orders, VendorApi vendors, ModifierApi modifiers, PricingApi pricing, CostAllocationApi allocation, LedgerApi ledger,
                    CompanyApi company, com.app.ledger.application.PaymentModeService paymentModes,
                    com.app.vendor.application.ItemSubsidyService itemSubsidies,
                    ApplicationEventPublisher events, org.springframework.jdbc.core.JdbcTemplate db,
                    @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.orders = orders;
        this.vendors = vendors;
        this.modifiers = modifiers;
        this.pricing = pricing;
        this.allocation = allocation;
        this.ledger = ledger;
        this.company = company;
        this.paymentModes = paymentModes;
        this.itemSubsidies = itemSubsidies;
        this.events = events;
        this.db = db;
        this.zone = ZoneId.of(zone);
    }

    private record Computed(VendorView vendor, List<OrderLineView> lines, Money itemsTotal, Quote quote, AllocationResult allocated) {}

    /** The single pricing path used by both the preview and the real order, so they can never disagree. */
    private Computed compute(UUID tenantId, UUID employeeId, PlaceOrderCommand cmd) {
        EmployeeView employee = company.findEmployee(tenantId, employeeId).orElseThrow(() -> new NotFoundException("Employee not found"));
        VendorView vendor = vendors.findVendor(tenantId, cmd.vendorId()).orElseThrow(() -> new NotFoundException("Vendor not found"));
        if (!vendor.active()) throw new ConflictException("VENDOR_INACTIVE: " + vendor.name() + " is not taking orders");
        // A restaurant that paused itself stops taking orders; its account and its history stay untouched.
        var pause = db.query("select coalesce(paused,false), pause_reason, paused_until from vendor.vendor_profiles where tenant_id=? and vendor_id=?",
                (rs, n) -> new Object[]{rs.getBoolean(1), rs.getString(2), rs.getObject(3, java.time.OffsetDateTime.class)},
                tenantId, vendor.id());
        if (!pause.isEmpty()) {
            boolean paused = (Boolean) pause.get(0)[0];
            java.time.OffsetDateTime until = (java.time.OffsetDateTime) pause.get(0)[2];
            if (paused && (until == null || until.isAfter(java.time.OffsetDateTime.now())))
                throw new ConflictException("VENDOR_PAUSED: " + vendor.name() + " stopped taking orders"
                        + (pause.get(0)[1] == null ? "" : " (" + pause.get(0)[1] + ")"));
        }

        Map<LineKey, Integer> quantities = mergeLines(cmd.lines());
        Map<UUID, PricedItem> priced = new LinkedHashMap<>();
        java.util.Set<UUID> itemIds = new java.util.LinkedHashSet<>();
        for (LineKey k : quantities.keySet()) itemIds.add(k.itemId());
        for (PricedItem p : vendors.priceItems(tenantId, vendor.id(), itemIds)) priced.put(p.itemId(), p);

        List<OrderLineView> lines = new ArrayList<>();
        List<QuoteLine> quoteLines = new ArrayList<>();
        Money itemsTotal = Money.zero(Money.EGP);
        int totalQuantity = 0;
        for (Map.Entry<LineKey, Integer> e : quantities.entrySet()) {
            PricedItem item = priced.get(e.getKey().itemId());
            if (!item.available()) throw new ConflictException("ITEM_UNAVAILABLE: " + item.name());
            // Sizes and add-ons are validated and priced here, on the server, from the catalog.
            ModifierApi.Resolved chosen = modifiers.resolve(tenantId, item.itemId(), e.getKey().optionIds());
            Money unitPrice = item.price().plus(chosen.priceDelta());
            Money lineTotal = unitPrice.times(BigDecimal.valueOf(e.getValue()));
            lines.add(new OrderLineView(item.itemId(), item.name(), unitPrice, e.getValue(), lineTotal,
                    chosen.summary().isBlank() ? null : chosen.summary(), chosen.optionIds()));
            quoteLines.add(new QuoteLine(item.itemId().toString(), ServiceType.EXTERNAL_ORDER, item.itemId().toString(),
                    item.categoryId().toString(), vendor.id().toString(), lineTotal));
            itemsTotal = itemsTotal.plus(lineTotal);
            totalQuantity += e.getValue();
        }

        ZonedDateTime now = ZonedDateTime.now(zone);
        // A minimum order is the restaurant's rule, so it is checked before any money is quoted.
        java.math.BigDecimal minimum = db.query("select min_order_amount from vendor.vendor_profiles where tenant_id=? and vendor_id=?",
                (rs, n) -> rs.getBigDecimal(1), tenantId, vendor.id()).stream().findFirst().orElse(null);
        if (minimum != null && minimum.signum() > 0 && itemsTotal.amount().compareTo(minimum) < 0)
            throw new ConflictException("MIN_ORDER: " + vendor.name() + " takes orders from " + minimum + " " + Money.EGP.getCurrencyCode());
        RemainingAllowance remaining = ledger.remainingAllowance(tenantId, employeeId, now);
        // an item's own flag outranks the company's policies, so it travels with the quote
        var flags = itemSubsidies.flagsFor(tenantId, quoteLines.stream().map(QuoteLine::itemId).toList());
        Quote quote = pricing.quote(tenantId, new QuoteRequest(Money.EGP,
                employee.departmentId() == null ? null : employee.departmentId().toString(), now, quoteLines, vendor.deliveryFee(),
                new EmployeeLimits(remaining.perOrderCap(), remaining.daily(), remaining.monthly()), flags));

        AllocationResult allocated = allocation.allocate(new AllocationRequest(Money.EGP,
                List.of(new Participant(employeeId, itemsTotal, totalQuantity)), null,
                SharedAmount.of(vendor.deliveryFee(), AllocationRule.EQUAL), null,
                SharedAmount.of(quote.totalSubsidy(), AllocationRule.EQUAL)));
        return new Computed(vendor, lines, itemsTotal, quote, allocated);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderQuoteView quote(UUID tenantId, UUID employeeId, PlaceOrderCommand cmd) {
        Computed c = compute(tenantId, employeeId, cmd);
        ParticipantAllocation mine = c.allocated().lines().get(0);
        return new OrderQuoteView(c.vendor().id(), c.vendor().name(), c.lines(), c.itemsTotal(), c.vendor().deliveryFee(),
                c.quote().deliverySubsidy(), mine.companySubsidy(), mine.employeePays(), c.quote().notes());
    }

    @Override
    public OrderView placeOrder(UUID tenantId, UUID employeeId, PlaceOrderCommand cmd, String idempotencyKey) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<Order> existing = orders.findByIdempotencyKey(tenantId, employeeId, idempotencyKey);
            if (existing.isPresent()) return view(tenantId, existing.get());
        }
        // A time that has already gone cannot be delivered: refusing it here keeps a past order from reaching a vendor's
        // screen, where it would sit as a job nobody can cook.
        if (cmd.scheduledFor() != null && !cmd.scheduledFor().isAfter(java.time.Instant.now()))
            throw new com.app.shared.DomainException("SCHEDULE_IN_PAST: the delivery time "
                    + cmd.scheduledFor() + " has already passed; send a coming time");
        Computed c = compute(tenantId, employeeId, cmd);
        ParticipantAllocation mine = c.allocated().lines().get(0);

        // Cash or deferred: the order says how it was paid, and the company setting only supplies the default.
        String paymentMode = cmd.paymentMode() == null || cmd.paymentMode().isBlank()
                ? paymentModes.mode(tenantId).name() : cmd.paymentMode().trim().toUpperCase();
        boolean cash = "CASH".equals(paymentMode);

        UUID orderId = UUID.randomUUID();
        PostedTransaction charge = ledger.postOrderCharge(tenantId, orderId, c.allocated(), cash, employeeId, "order-" + orderId);
        Order order = orders.save(new Order(orderId, tenantId, employeeId, c.vendor().id(), c.vendor().name(), OrderStatus.SUBMITTED,
                PaymentStatus.UNPAID, c.lines(), c.itemsTotal(), c.vendor().deliveryFee(), mine.companySubsidy(), mine.employeePays(),
                cmd.note(), idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey, charge.transactionId(), Instant.now(), null,
                cmd.deliveryLatitude(), cmd.deliveryLongitude(), cmd.deliveryLabel(), cmd.deliveryNote(), cmd.scheduledFor(), c.vendor().prepMinutes()));
        db.update("update ordering.orders set payment_mode=? where tenant_id=? and id=?", paymentMode, tenantId, orderId);
        recordHistory(tenantId, orderId, OrderStatus.SUBMITTED, employeeId, null);
        audit(tenantId, employeeId, "ORDER_PLACED", "ORDER", orderId,
                "{\"vendor\":\"" + c.vendor().name().replace("\"", "'") + "\",\"total\":\"" + c.itemsTotal().amount().toPlainString()
                        + "\",\"employeePays\":\"" + mine.employeePays().amount().toPlainString() + "\",\"paymentMode\":\"" + paymentMode + "\"}");
        events.publishEvent(new OrderStatusChanged(tenantId, orderId, employeeId, OrderStatus.SUBMITTED, employeeId));
        return view(tenantId, order);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrderView> findOrder(UUID tenantId, UUID orderId) {
        return orders.findById(tenantId, orderId).map(o -> view(tenantId, o));
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderView> myOrders(UUID tenantId, UUID employeeId, int page, int size) {
        return orders.findByEmployee(tenantId, employeeId, page, size).stream().map(o -> view(tenantId, o)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderView> orders(UUID tenantId, OrderStatus status, int page, int size) {
        return orders.findAll(tenantId, status, page, size).stream().filter(o -> o.status() != OrderStatus.SHARED)   // shared orders are handled as group orders
                .map(o -> view(tenantId, o)).toList();
    }

    @Override
    public List<OrderView> orders(UUID tenantId, OrderStatus status, java.util.Collection<UUID> vendorIds, int page, int size) {
        return orders.findAllForVendors(tenantId, status, vendorIds, page, size).stream().filter(o -> o.status() != OrderStatus.SHARED)
                .map(o -> view(tenantId, o)).toList();
    }

    @Override
    public OrderView cancelOwn(UUID tenantId, UUID employeeId, UUID orderId) {
        Order order = load(tenantId, orderId);
        if (!order.employeeId().equals(employeeId)) throw new NotFoundException("Order not found");
        // A closed order says how it closed. Telling someone the cutoff passed, or that the kitchen is cooking, about an
        // order that was already called off is a wrong answer dressed as a rule.
        refuseClosedOrder(order, "cancelled");
        // The kitchen has started: the food is already being made, so this is no longer the employee's decision. He asks,
        // and the kitchen alone answers.
        if (order.status() == OrderStatus.PREPARING) return requestCancel(tenantId, order, employeeId);
        // The cutoff is the order's own: the kitchen's prep time as it was when the order was placed, counted back from
        // the pickup time. Starting early does not close the door — only the clock does.
        if (!order.canChange(java.time.Instant.now())) {
            throw new ConflictException("ORDER_CUTOFF_PASSED: this order can no longer be cancelled; its cutoff was "
                    + order.cancellationCutoff());
        }
        return move(tenantId, order, OrderAction.CANCEL, Actor.EMPLOYEE, employeeId);
    }

    /**
     * An order that is over is not waiting for a rule about timing: it is cancelled, rejected or delivered, and that is
     * what the person is told, in the words of the state it is actually in.
     */
    private void refuseClosedOrder(Order order, String what) {
        switch (order.status()) {
            case CANCELLED -> throw new ConflictException("ORDER_ALREADY_CANCELLED: this order was cancelled, so it cannot be " + what);
            case REJECTED -> throw new ConflictException("ORDER_ALREADY_REJECTED: the restaurant rejected this order, so it cannot be " + what);
            case DELIVERED -> throw new ConflictException("ORDER_ALREADY_DELIVERED: this order was delivered, so it cannot be " + what);
            case SHARED -> throw new ConflictException("ORDER_ALREADY_SHARED: this order became a shared order, so it cannot be " + what);
            default -> { }
        }
    }

    /** Asking twice is one question: a second press answers with the order as it stands, not with an error. */
    private OrderView requestCancel(UUID tenantId, Order order, UUID employeeId) {
        if ("PENDING".equals(cancelRequestStatus(tenantId, order.id()))) return view(tenantId, order);
        db.update("update ordering.orders set cancel_requested_at=now(), cancel_request_status='PENDING' where tenant_id=? and id=?",
                tenantId, order.id());
        recordHistory(tenantId, order.id(), order.status(), employeeId, "CANCEL_REQUESTED");
        events.publishEvent(new OrderStatusChanged(tenantId, order.id(), order.employeeId(), order.status(), employeeId));
        return view(tenantId, order);
    }

    @Override
    public OrderView decideCancelRequest(UUID tenantId, UUID orderId, UUID actorEmployeeId, boolean accept) {
        Order order = load(tenantId, orderId);
        String pending = cancelRequestStatus(tenantId, orderId);
        if (!"PENDING".equals(pending)) {
            // The same answer twice, or an answer to a question nobody asked.
            if (accept && order.status() == OrderStatus.CANCELLED) return view(tenantId, order);
            throw new ConflictException("NO_CANCEL_REQUEST: there is no open cancel request on this order");
        }
        db.update("update ordering.orders set cancel_request_status=? where tenant_id=? and id=?", accept ? "APPROVED" : "REJECTED", tenantId, orderId);
        audit(tenantId, actorEmployeeId, "ORDER_CANCEL_REQUEST_" + (accept ? "ACCEPTED" : "REFUSED"), "ORDER", orderId, "{}");
        if (!accept) {
            recordHistory(tenantId, orderId, order.status(), actorEmployeeId, "CANCEL_REQUEST_REJECTED");
            events.publishEvent(new OrderStatusChanged(tenantId, orderId, order.employeeId(), order.status(), actorEmployeeId));
            return view(tenantId, order);
        }
        return move(tenantId, order, OrderAction.CANCEL, Actor.STAFF, actorEmployeeId);
    }

    /**
     * Read as a list and then look: a stream over a row whose value is null throws before it can mean "no request", which
     * is exactly the state every order starts in.
     */
    private String cancelRequestStatus(UUID tenantId, UUID orderId) {
        java.util.List<String> rows = db.query("select cancel_request_status from ordering.orders where tenant_id=? and id=?",
                (rs, n) -> rs.getString(1), tenantId, orderId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * The employee changes what is in their own order. Same cutoff as cancelling, same pricing path as placing: the money
     * already charged is reversed and the new total is charged, so the ledger always matches what the order says.
     */
    @Override
    public OrderView editOwn(UUID tenantId, UUID employeeId, UUID orderId, PlaceOrderCommand cmd) {
        Order order = load(tenantId, orderId);
        if (!order.employeeId().equals(employeeId)) throw new NotFoundException("Order not found");
        refuseClosedOrder(order, "changed");
        if (order.status() != OrderStatus.SUBMITTED && order.status() != OrderStatus.ACCEPTED) {
            throw new ConflictException("ORDER_NOT_EDITABLE: the kitchen has started preparing this order");
        }
        if (!order.canChange(java.time.Instant.now())) {
            throw new ConflictException("ORDER_CUTOFF_PASSED: this order can no longer be edited; its cutoff was "
                    + order.cancellationCutoff());
        }
        // The vendor cannot change on an edit: the food is already that kitchen's job.
        PlaceOrderCommand same = new PlaceOrderCommand(order.vendorId(), cmd.lines(), cmd.note(),
                order.deliveryLatitude(), order.deliveryLongitude(), order.deliveryLabel(), order.deliveryNote(), order.scheduledFor(), null);
        Computed c = compute(tenantId, employeeId, same);
        ParticipantAllocation mine = c.allocated().lines().get(0);
        if (order.ledgerTransactionId() != null) {
            ledger.reverse(tenantId, order.ledgerTransactionId(), com.app.ledger.TransactionType.CORRECTION, employeeId,
                    "edit-" + orderId + "-" + java.util.UUID.randomUUID());
        }
        boolean cashEdit = "CASH".equals(db.query("select payment_mode from ordering.orders where tenant_id=? and id=?",
                (rs, n) -> rs.getString(1), tenantId, orderId).stream().findFirst().orElse("DEFERRED"));
        PostedTransaction charge = ledger.postOrderCharge(tenantId, orderId, c.allocated(), cashEdit, employeeId,
                "edit-" + orderId + "-" + java.util.UUID.randomUUID());
        Order saved = orders.save(new Order(order.id(), tenantId, employeeId, order.vendorId(), order.vendorName(), order.status(),
                order.paymentStatus(), c.lines(), c.itemsTotal(), c.vendor().deliveryFee(), mine.companySubsidy(), mine.employeePays(),
                same.note(), order.idempotencyKey(), charge.transactionId(), order.createdAt(), order.deliveredAt(),
                order.deliveryLatitude(), order.deliveryLongitude(), order.deliveryLabel(), order.deliveryNote(),
                order.scheduledFor(), order.prepMinutes()));
        audit(tenantId, employeeId, "ORDER_EDITED", "ORDER", orderId,
                "{\"total\":\"" + c.itemsTotal().amount().toPlainString() + "\",\"employeePays\":\"" + mine.employeePays().amount().toPlainString() + "\"}");
        events.publishEvent(new OrderStatusChanged(tenantId, orderId, employeeId, order.status(), employeeId));
        return view(tenantId, saved);
    }

    /**
     * A kitchen that has already started an order can still call it off, and it must cost the employee nothing: the
     * charge is reversed (the employee's money back, the company's share released), anything still waiting to be paid is
     * cancelled so no cash is ever collected for it, and the reason stays on the order.
     */
    @Override
    public OrderView vendorCancel(UUID tenantId, UUID orderId, UUID actorEmployeeId, String reason) {
        if (reason == null || reason.isBlank()) throw new DomainException("CANCELLATION_REASON_REQUIRED: say why the order was called off");
        Order order = load(tenantId, orderId);
        if (order.status() != OrderStatus.PREPARING && order.status() != OrderStatus.READY) {
            throw new ConflictException("ORDER_NOT_CANCELLABLE: the order is " + order.status());
        }
        if (order.ledgerTransactionId() != null) {
            ledger.reverse(tenantId, order.ledgerTransactionId(), TransactionType.CANCELLATION_ADJUSTMENT, actorEmployeeId,
                    "vendor-cancel-" + orderId);
        }
        db.update("""
                update public.payment_intents set status = 'CANCELLED', updated_at = now()
                 where tenant_id = ? and order_id = ? and status in ('PENDING_PROVIDER','REQUIRES_PROVIDER_CONFIGURATION','PENDING_PAYROLL_EXPORT')
                """, tenantId, orderId);
        Order saved = orders.save(callOffCash(tenantId, orderId)
                ? order.withStatus(OrderStatus.CANCELLED).withPaymentStatus(PaymentStatus.REFUND_PENDING)
                : order.withStatus(OrderStatus.CANCELLED));
        db.update("update ordering.orders set cancellation_reason = ? where tenant_id = ? and id = ?", reason.trim(), tenantId, orderId);
        recordHistory(tenantId, orderId, OrderStatus.CANCELLED, actorEmployeeId, reason.trim());
        audit(tenantId, actorEmployeeId, "ORDER_CANCELLED", "ORDER", orderId,
                "{\"by\":\"vendor\",\"amount\":\"" + order.employeePays().amount().toPlainString() + "\",\"reason\":\"" + reason.trim().replace("\"", "'") + "\"}");
        events.publishEvent(new OrderStatusChanged(tenantId, orderId, order.employeeId(), OrderStatus.CANCELLED, actorEmployeeId));
        return view(tenantId, saved);
    }

    /**
     * Cash for a cancelled order: the money may already be with the office boy, so the payment stops asking for a
     * confirmation nobody needs and asks for the money back instead. Says whether anything was marked that way.
     */
    private boolean callOffCash(UUID tenantId, UUID orderId) {
        // Only cash the office boy said he has in his hand comes back: money nobody collected is called off, and the
        // order owes nothing to anybody. The two cases look identical in the status alone, which is why the mark exists.
        Integer inHand = db.queryForObject("""
                select count(*) from public.payment_intents
                 where tenant_id = ? and order_id = ? and provider = 'CASH' and status = 'PENDING_CASH_CONFIRMATION'
                   and cash_collected_at is not null
                """, Integer.class, tenantId, orderId);
        boolean refundOwed = inHand != null && inHand > 0;
        if (refundOwed) {
            db.update("""
                    update public.payment_intents set status = 'REFUND_PENDING', updated_at = now()
                     where tenant_id = ? and order_id = ? and provider = 'CASH' and status = 'PENDING_CASH_CONFIRMATION'
                       and cash_collected_at is not null
                    """, tenantId, orderId);
        }
        db.update("""
                update public.payment_intents set status = 'CANCELLED', updated_at = now()
                 where tenant_id = ? and order_id = ? and status = 'PENDING_CASH_CONFIRMATION'
                """, tenantId, orderId);
        return refundOwed;
    }

    /**
     * The restaurant never answered. The order is called off with a reason the employee can read, anything still waiting
     * to be paid is cancelled so no cash is collected for a meal nobody cooked, and an order that was already paid is
     * marked for a refund instead of being reversed behind finance's back.
     *
     * <p>Returns false when the order is no longer waiting for an answer: a kitchen that accepted it in the meantime owns
     * it, and the sweep must not take it away.
     */
    boolean cancelUnanswered(UUID tenantId, UUID orderId, String reason) {
        Order order = load(tenantId, orderId);
        if (order.status() != OrderStatus.SUBMITTED) return false;
        db.update("""
                update public.payment_intents set status = 'CANCELLED', updated_at = now()
                 where tenant_id = ? and order_id = ?
                   and status in ('PENDING_CASH_CONFIRMATION','PENDING_PAYROLL_EXPORT','PENDING_PROVIDER','REQUIRES_PROVIDER_CONFIGURATION')
                """, tenantId, orderId);
        Order saved = order.withStatus(OrderStatus.CANCELLED);
        if (order.paymentStatus() == PaymentStatus.PAID) saved = saved.withPaymentStatus(PaymentStatus.REFUND_PENDING);
        saved = orders.save(saved);
        db.update("update ordering.orders set cancellation_reason = ? where tenant_id = ? and id = ?", reason, tenantId, orderId);
        recordHistory(tenantId, orderId, OrderStatus.CANCELLED, null, reason);
        audit(tenantId, null, "ORDER_CANCELLED", "ORDER", orderId,
                "{\"by\":\"no answer from the restaurant\",\"payment\":\"" + saved.paymentStatus() + "\"}");
        events.publishEvent(new OrderStatusChanged(tenantId, orderId, order.employeeId(), OrderStatus.CANCELLED, null));
        return true;
    }

    @Override
    public OrderView transition(UUID tenantId, UUID orderId, OrderAction action, UUID actorEmployeeId) {
        return transition(tenantId, orderId, action, actorEmployeeId, null);
    }

    @Override
    public OrderView transition(UUID tenantId, UUID orderId, OrderAction action, UUID actorEmployeeId, String reason) {
        return move(tenantId, load(tenantId, orderId), action, Actor.STAFF, actorEmployeeId, reason);
    }

    private OrderView move(UUID tenantId, Order order, OrderAction action, Actor actor, UUID actorId) {
        return move(tenantId, order, action, actor, actorId, null);
    }

    private OrderView move(UUID tenantId, Order order, OrderAction action, Actor actor, UUID actorId, String reason) {
        OrderStatus next = OrderStateMachine.apply(order.status(), action, actor);
        // An order asked for a later time is not ready early: a kitchen that marks it ready at nine in the morning for a
        // meal at ten tomorrow hands the driver a cold plate and the employee a delivery nobody ordered yet.
        if (next == OrderStatus.READY && order.scheduledFor() != null && java.time.Instant.now().isBefore(order.scheduledFor())) {
            throw new ConflictException("ORDER_SCHEDULED_FOR_LATER: الطلب ده محجوز لوقت لسه ما جاش، مش ينفع يبقى جاهز قبل ميعاده");
        }
        if (OrderStateMachine.releasesMoney(next)) {
            ledger.reverse(tenantId, order.ledgerTransactionId(), TransactionType.CANCELLATION_ADJUSTMENT, actorId, "reverse-" + order.id());
        }
        // A cancelled order takes no money: what was never collected is called off here, and what the office boy already
        // has in his hand is marked for a refund instead of sitting as a payment waiting for a confirmation nobody needs.
        boolean moneyToGiveBack = false;
        if (next == OrderStatus.CANCELLED || next == OrderStatus.REJECTED) {
            // Nothing was collected for a gateway or salary payment still waiting, so those are simply called off.
            db.update("""
                    update public.payment_intents set status = 'CANCELLED', updated_at = now()
                     where tenant_id = ? and order_id = ?
                       and status in ('PENDING_PROVIDER','REQUIRES_PROVIDER_CONFIGURATION','PENDING_PAYROLL_EXPORT')
                    """, tenantId, order.id());
            // Cash is different: the office boy may already have it in his hand, so the order says a refund is owed
            // instead of leaving a payment on a meal nobody will cook.
            moneyToGiveBack = callOffCash(tenantId, order.id());
        }
        Order saved = orders.save(moneyToGiveBack ? order.withStatus(next).withPaymentStatus(PaymentStatus.REFUND_PENDING) : order.withStatus(next));
        // What the person said when they refused or called it off stays on the order: a refusal with no reason tells the
        // employee nothing, and the notification carries it too.
        String why = reason == null || reason.isBlank() ? null : reason.trim();
        if (why != null) db.update("update ordering.orders set cancellation_reason=? where tenant_id=? and id=?", why, tenantId, order.id());
        // An order that is delivered is over: a cancel request still open on it is answered by the fact itself, so it is
        // closed here instead of staying PENDING on an order nobody can cancel any more.
        if (next == OrderStatus.DELIVERED && "PENDING".equals(cancelRequestStatus(tenantId, order.id()))) {
            db.update("update ordering.orders set cancel_request_status='REJECTED' where tenant_id=? and id=?", tenantId, order.id());
            recordHistory(tenantId, order.id(), next, actorId, "CANCEL_REQUEST_CLOSED_BY_DELIVERY");
        }
        recordHistory(tenantId, order.id(), next, actorId, why);
        audit(tenantId, actorId, "ORDER_" + next.name(), "ORDER", order.id(),
                "{\"from\":\"" + order.status() + "\",\"to\":\"" + next + "\",\"amount\":\"" + order.employeePays().amount().toPlainString() + "\""
                        + (why == null ? "" : ",\"reason\":\"" + why.replace("\"", "'") + "\"") + "}");
        events.publishEvent(new OrderStatusChanged(tenantId, order.id(), order.employeeId(), next, actorId));
        return view(tenantId, saved);
    }

    /** One audit row per money event. Written here rather than through the request-scoped service so a job can record too. */
    private void audit(UUID tenantId, UUID actorId, String action, String resourceType, UUID resourceId, String json) {
        db.update("insert into audit_log(id,tenant_id,actor_id,action,resource_type,resource_id,details) values(?,?,?,?,?,?,cast(? as jsonb))",
                UUID.randomUUID(), tenantId, actorId, action, resourceType, resourceId.toString(), json == null || json.isBlank() ? "{}" : json);
    }

    private Order load(UUID tenantId, UUID orderId) {
        return orders.findById(tenantId, orderId).orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND"));
    }

    /** The same item with different options is a different line; the same item with the same options is merged. */
    private record LineKey(UUID itemId, List<UUID> optionIds) {}

    private static Map<LineKey, Integer> mergeLines(List<OrderLineInput> input) {
        if (input == null || input.isEmpty()) throw new DomainException("An order needs at least one item");
        Map<LineKey, Integer> merged = new LinkedHashMap<>();
        for (OrderLineInput l : input) {
            if (l.itemId() == null || l.quantity() < 1 || l.quantity() > MAX_QUANTITY) {
                throw new DomainException("Each quantity must be between 1 and " + MAX_QUANTITY);
            }
            List<UUID> options = l.optionIds().stream().sorted().toList();
            merged.merge(new LineKey(l.itemId(), options), l.quantity(), Integer::sum);
        }
        if (merged.size() > MAX_LINES) throw new DomainException("Too many different items in one order");
        merged.replaceAll((k, v) -> Math.min(v, MAX_QUANTITY));
        return merged;
    }

    private OrderView view(UUID tenantId, Order o) {
        String name = company.findEmployee(tenantId, o.employeeId()).map(EmployeeView::fullName).orElse("");
        java.time.Instant now = java.time.Instant.now();
        String[] extra = db.query("select payment_mode, cancel_request_status, cancellation_reason from ordering.orders where tenant_id=? and id=?",
                (rs, n) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3)}, tenantId, o.id())
                .stream().findFirst().orElse(new String[]{null, null, null});
        // The employee's own hand on the order ends when the kitchen starts: from PREPARING he asks instead, so neither
        // cancelling nor editing is his any more, and the screen must not offer either.
        boolean changeable = (o.status() == OrderStatus.SUBMITTED || o.status() == OrderStatus.ACCEPTED) && now.isBefore(o.cancellationCutoff());
        // A cancelled or rejected order owes nothing: "unpaid" on an order nobody will ever pay is a wrong answer on a
        // screen, and the person reading it cannot tell whether money is still expected from them.
        boolean over = o.status() == OrderStatus.CANCELLED || o.status() == OrderStatus.REJECTED;
        // ... unless the money is on its way back: a cancelled order the office boy still owes cash for is not "nothing
        // to pay", and a screen that said so hid the refund from the person waiting for it.
        PaymentStatus shown = over && o.paymentStatus() != PaymentStatus.REFUND_PENDING ? PaymentStatus.NONE : o.paymentStatus();
        return new OrderView(o.id(), o.employeeId(), name, o.vendorId(), o.vendorName(), o.status(),
                shown, o.lines(),
                o.itemsTotal(), o.deliveryFee(), o.companySubsidy(), o.employeePays(), o.note(), o.createdAt(),
                o.deliveryLatitude(), o.deliveryLongitude(), o.deliveryLabel(), o.deliveryNote(), o.scheduledFor(),
                o.prepMinutes(), o.cancellationCutoff(), changeable, changeable, history(tenantId, o.id()),
                extra[0], extra[1], extra[2]);
    }

    /** Writes one step of the order's life. Nothing else in the system may rewrite it. */
    private void recordHistory(UUID tenantId, UUID orderId, OrderStatus status, UUID byEmployeeId, String reason) {
        db.update("insert into ordering.order_status_history(id,tenant_id,order_id,status,at,by_employee_id,reason) values(?,?,?,?,now(),?,?)",
                UUID.randomUUID(), tenantId, orderId, status.name(), byEmployeeId, reason);
    }

    private java.util.List<OrderHistoryView> history(UUID tenantId, UUID orderId) {
        return db.query("""
                select h.at, h.status, e.full_name, h.reason
                  from ordering.order_status_history h
                  left join company.employees e on e.id = h.by_employee_id
                 where h.tenant_id = ? and h.order_id = ?
                 order by h.at, h.status
                """, (rs, n) -> new OrderHistoryView(rs.getObject(1, java.time.OffsetDateTime.class).toInstant(),
                OrderStatus.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4)), tenantId, orderId);
    }
}
