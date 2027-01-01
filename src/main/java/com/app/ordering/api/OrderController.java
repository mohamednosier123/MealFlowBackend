package com.app.ordering.api;

import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.ordering.OrderAction;
import com.app.ordering.OrderLineInput;
import com.app.ordering.OrderLineView;
import com.app.ordering.OrderStatus;
import com.app.ordering.OrderView;
import com.app.ordering.OrderingApi;
import com.app.ordering.PaymentStatus;
import com.app.ordering.PlaceOrderCommand;
import com.app.shared.NotFoundException;
import com.app.shared.TenantContext;
import com.app.shared.web.MoneyDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
class OrderController {

    private static final String STAFF = "hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER')";
    private static final Map<String, OrderAction> ACTIONS = Map.of("accept", OrderAction.ACCEPT, "reject", OrderAction.REJECT,
            "prepare", OrderAction.PREPARE, "ready", OrderAction.MARK_READY, "deliver", OrderAction.DELIVER, "cancel", OrderAction.CANCEL);

    record LineRequest(@NotNull UUID itemId, @Positive int quantity, List<UUID> optionIds) {}
    /** The note is a note: a few words for the kitchen, not a document. */
    record PlaceOrderRequest(@NotNull UUID vendorId, @NotEmpty List<@Valid LineRequest> lines,
                             @jakarta.validation.constraints.Size(max = 300) String note,
                             @jakarta.validation.constraints.DecimalMin("-90.0") @jakarta.validation.constraints.DecimalMax("90.0") java.math.BigDecimal deliveryLatitude,
                             @jakarta.validation.constraints.DecimalMin("-180.0") @jakarta.validation.constraints.DecimalMax("180.0") java.math.BigDecimal deliveryLongitude,
                             @jakarta.validation.constraints.Size(max = 200) String deliveryLabel,
                             @jakarta.validation.constraints.Size(max = 300) String deliveryNote,
                             java.time.Instant scheduledFor,
                             @jakarta.validation.constraints.Pattern(regexp = "CASH|DEFERRED") String paymentMode,
                             // The buffet and the office take the key in the body; an order took it only in a header, so a
                             // client that did not send the header made two orders out of a double tap.
                             @jakarta.validation.constraints.Size(max = 100) String idempotencyKey) {}
    record EditOrderRequest(@NotEmpty List<@Valid LineRequest> lines, @jakarta.validation.constraints.Size(max = 300) String note) {}

    record LineResponse(UUID itemId, String name, MoneyDto unitPrice, int quantity, MoneyDto total, String options) {}
    record OrderResponse(UUID id, UUID employeeId, String employeeName, UUID vendorId, String vendorName, OrderStatus status,
                         PaymentStatus paymentStatus, List<LineResponse> lines, MoneyDto itemsTotal, MoneyDto deliveryFee,
                         MoneyDto companySubsidy, MoneyDto employeePays, String note, Instant createdAt,
                         java.math.BigDecimal deliveryLatitude, java.math.BigDecimal deliveryLongitude,
                         String deliveryLabel, String deliveryNote, Instant scheduledFor, Integer prepMinutes,
                         Instant cancellationCutoffAt, boolean canCancel, boolean canEdit, List<HistoryResponse> history,
                         String cancelRequestStatus, String cancellationReason) {}
    record HistoryResponse(Instant at, OrderStatus status, String by, String reason) {}

    record NoteResponse(UUID policyId, String policyName, String scope, String kind, java.math.BigDecimal value, MoneyDto amount) {}

    record QuoteResponse(UUID vendorId, String vendorName, List<LineResponse> lines, MoneyDto itemsTotal, MoneyDto deliveryFee,
                         MoneyDto deliverySubsidy, MoneyDto companySubsidy, MoneyDto employeePays, List<NoteResponse> notes) {}

    private final OrderingApi ordering;
    private final CompanyApi company;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    OrderController(OrderingApi ordering, CompanyApi company, org.springframework.jdbc.core.JdbcTemplate db) {
        this.ordering = ordering;
        this.company = company;
        this.db = db;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    OrderResponse place(@Valid @RequestBody PlaceOrderRequest r, @RequestHeader(value = "Idempotency-Key", required = false) String key,
                        @AuthenticationPrincipal Jwt jwt) {
        PlaceOrderCommand cmd = new PlaceOrderCommand(r.vendorId(), r.lines().stream().map(l -> new OrderLineInput(l.itemId(), l.quantity(), l.optionIds())).toList(), r.note(),
                r.deliveryLatitude(), r.deliveryLongitude(), r.deliveryLabel(), r.deliveryNote(), r.scheduledFor(), r.paymentMode());
        // The header wins when both are sent; the body is what a client that cannot set a header uses.
        String idempotency = key != null && !key.isBlank() ? key : r.idempotencyKey();
        return response(ordering.placeOrder(TenantContext.require(), employee(jwt).id(), cmd, idempotency));
    }

    /** Exact price and subsidy for the same request, computed by the same code that places the order. Nothing is saved. */
    @PostMapping("/quote")
    QuoteResponse quote(@Valid @RequestBody PlaceOrderRequest r, @AuthenticationPrincipal Jwt jwt) {
        PlaceOrderCommand cmd = new PlaceOrderCommand(r.vendorId(), r.lines().stream().map(l -> new OrderLineInput(l.itemId(), l.quantity(), l.optionIds())).toList(), r.note(),
                r.deliveryLatitude(), r.deliveryLongitude(), r.deliveryLabel(), r.deliveryNote(), r.scheduledFor(), r.paymentMode());
        var q = ordering.quote(TenantContext.require(), employee(jwt).id(), cmd);
        return new QuoteResponse(q.vendorId(), q.vendorName(), q.lines().stream().map(OrderController::line).toList(), MoneyDto.of(q.itemsTotal()),
                MoneyDto.of(q.deliveryFee()), MoneyDto.of(q.deliverySubsidy()), MoneyDto.of(q.companySubsidy()), MoneyDto.of(q.employeePays()), q.notes().stream().map(n -> new NoteResponse(n.policyId(), n.policyName(), n.scope(), n.kind(), n.value(), MoneyDto.of(n.amount()))).toList());
    }

    @GetMapping("/mine")
    List<OrderResponse> mine(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ordering.myOrders(TenantContext.require(), employee(jwt).id(), Math.max(page, 0), clamp(size)).stream().map(OrderController::response).toList();
    }

    /**
     * Staff order list. A company admin sees the whole company; a vendor manager sees only the orders of the restaurants
     * they run, which is looked up from vendor.vendor_managers rather than trusted from the client.
     */
    @GetMapping
    @PreAuthorize(STAFF)
    List<OrderResponse> all(@RequestParam(required = false) OrderStatus status, @RequestParam(defaultValue = "0") int page,
                            @RequestParam(defaultValue = "30") int size, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        UUID tenant = TenantContext.require();
        boolean companyAdmin = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_COMPANY_ADMIN"));
        if (companyAdmin) {
            return ordering.orders(tenant, status, Math.max(page, 0), clamp(size)).stream().map(OrderController::response).toList();
        }
        java.util.List<UUID> mine = managedVendorIds(tenant, employee(jwt).id());
        return ordering.orders(tenant, status, mine, Math.max(page, 0), clamp(size)).stream().map(OrderController::response).toList();
    }

    /** The vendors this employee is a manager of. Empty means they manage none, so they see no orders. */
    private java.util.List<UUID> managedVendorIds(UUID tenant, UUID employeeId) {
        return db.query("select vendor_id from vendor.vendor_managers where tenant_id=? and employee_id=?",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, employeeId);
    }

    @GetMapping("/{id}")
    OrderResponse get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        OrderView o = ordering.findOrder(TenantContext.require(), id).orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND"));
        boolean companyAdmin = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_COMPANY_ADMIN"));
        boolean vendorManager = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_VENDOR_MANAGER"));
        // The money desk and the system administrator read an order that is not theirs: they settle it and audit it,
        // and being told "not found" about an order the employee is looking at is a wrong answer.
        boolean finance = auth.getAuthorities().stream().anyMatch(a ->
                java.util.Set.of("ROLE_FINANCE_ADMIN", "ROLE_SUPER_ADMIN").contains(a.getAuthority()));
        boolean allowed = companyAdmin || finance
                || (vendorManager && managedVendorIds(TenantContext.require(), employee(jwt).id()).contains(o.vendorId()))
                || o.employeeId().equals(employee(jwt).id());
        if (!allowed) throw new NotFoundException("ORDER_NOT_FOUND");
        return response(o);
    }

    /**
     * The employee calls their own order off. Before the kitchen starts that is the end of it; once it has started, this
     * becomes a request the kitchen answers, and the order comes back still running with that request open.
     */
    @PostMapping("/{id}/cancel-mine")
    OrderResponse cancelMine(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return response(ordering.cancelOwn(TenantContext.require(), employee(jwt).id(), id));
    }

    /**
     * The kitchen answers an employee's cancel request. The kitchen alone decides it: an administrator does not cancel on
     * someone else's behalf here, and the employee cannot answer his own question.
     */
    @PostMapping("/{id}/cancel-request/{decision}")
    OrderResponse decideCancelRequest(@PathVariable UUID id, @PathVariable String decision, @AuthenticationPrincipal Jwt jwt) {
        if (!decision.equals("accept") && !decision.equals("reject")) throw new NotFoundException("Unknown decision");
        UUID tenant = TenantContext.require();
        UUID me = employee(jwt).id();
        OrderView o = ordering.findOrder(tenant, id).orElseThrow(() -> new NotFoundException("Order not found"));
        boolean vendorManager = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()
                .getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_VENDOR_MANAGER"));
        if (!vendorManager || !managedVendorIds(tenant, me).contains(o.vendorId())) throw new NotFoundException("Order not found");
        return response(ordering.decideCancelRequest(tenant, id, me, decision.equals("accept")));
    }

    /** The signed-in employee changes the items or the note of their own order, until the order's cutoff. */
    @PutMapping("/{id}/mine")
    OrderResponse editMine(@PathVariable UUID id, @Valid @RequestBody EditOrderRequest r, @AuthenticationPrincipal Jwt jwt) {
        PlaceOrderCommand cmd = new PlaceOrderCommand(null, r.lines().stream().map(l -> new OrderLineInput(l.itemId(), l.quantity(), l.optionIds())).toList(),
                r.note(), null, null, null, null, null, null);
        return response(ordering.editOwn(TenantContext.require(), employee(jwt).id(), id, cmd));
    }

    record VendorCancelRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 300) String reason) {}

    /** The kitchen calls off an order it has already started. The reason is required and stays on the order. */
    @PostMapping("/{id}/vendor-cancel")
    OrderResponse vendorCancel(@PathVariable UUID id, @Valid @RequestBody VendorCancelRequest r, @AuthenticationPrincipal Jwt jwt) {
        UUID tenant = TenantContext.require();
        UUID me = employee(jwt).id();
        OrderView o = ordering.findOrder(tenant, id).orElseThrow(() -> new NotFoundException("Order not found"));
        boolean companyAdmin = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()
                .getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_COMPANY_ADMIN"));
        if (!companyAdmin && !managedVendorIds(tenant, me).contains(o.vendorId())) throw new NotFoundException("Order not found");
        return response(ordering.vendorCancel(tenant, id, me, r.reason()));
    }

    /** What the kitchen says when it refuses an order or calls one off: it is kept on the order and shown to the employee. */
    record StaffActionRequest(@jakarta.validation.constraints.Size(max = 300) String reason) {}

    /** Staff actions: accept, reject, prepare, ready, deliver, cancel. */
    @PostMapping("/{id}/{action}")
    @PreAuthorize(STAFF)
    OrderResponse staffAction(@PathVariable UUID id, @PathVariable String action,
                              @RequestBody(required = false) StaffActionRequest body, @AuthenticationPrincipal Jwt jwt) {
        OrderAction a = ACTIONS.get(action);
        if (a == null) throw new NotFoundException("UNKNOWN_ACTION");
        UUID tenant = TenantContext.require();
        UUID me = employee(jwt).id();
        // A vendor manager acts only inside their own kitchens: reading someone else's order is refused, so is moving it.
        OrderView o = ordering.findOrder(tenant, id).orElseThrow(() -> new NotFoundException("Order not found"));
        boolean companyAdmin = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()
                .getAuthorities().stream().anyMatch(x -> x.getAuthority().equals("ROLE_COMPANY_ADMIN"));
        if (!companyAdmin && !managedVendorIds(tenant, me).contains(o.vendorId())) throw new NotFoundException("Order not found");
        return response(ordering.transition(tenant, id, a, me, body == null ? null : body.reason()));
    }

    private EmployeeView employee(Jwt jwt) {
        return company.findEmployeeByUser(TenantContext.require(), UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new NotFoundException("Employee profile not found"));
    }

    private static int clamp(int size) { return Math.min(Math.max(size, 1), 100); }

    private static OrderResponse response(OrderView o) {
        return new OrderResponse(o.id(), o.employeeId(), o.employeeName(), o.vendorId(), o.vendorName(), o.status(), o.paymentStatus(),
                o.lines().stream().map(OrderController::line).toList(), MoneyDto.of(o.itemsTotal()), MoneyDto.of(o.deliveryFee()),
                MoneyDto.of(o.companySubsidy()), MoneyDto.of(o.employeePays()), o.note(), o.createdAt(),
                o.deliveryLatitude(), o.deliveryLongitude(), o.deliveryLabel(), o.deliveryNote(), o.scheduledFor(),
                o.prepMinutes(), o.cancellationCutoffAt(), o.canCancel(), o.canEdit(),
                o.history().stream().map(h -> new HistoryResponse(h.at(), h.status(), h.by(), h.reason())).toList(), o.cancelRequestStatus(),
                o.cancellationReason());
    }

    private static LineResponse line(OrderLineView l) {
        return new LineResponse(l.itemId(), l.name(), MoneyDto.of(l.unitPrice()), l.quantity(), MoneyDto.of(l.total()), l.options());
    }
}
