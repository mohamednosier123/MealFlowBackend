package com.app.ordering.api;

import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.ordering.GroupMemberView;
import com.app.ordering.GroupMessageKind;
import com.app.ordering.GroupMessageView;
import com.app.ordering.GroupOrderApi;
import com.app.ordering.GroupOrderStatus;
import com.app.ordering.GroupOrderSummary;
import com.app.ordering.GroupOrderView;
import com.app.ordering.OrderAction;
import com.app.ordering.OrderLineInput;
import com.app.ordering.OrderLineView;
import com.app.shared.NotFoundException;
import com.app.shared.TenantContext;
import com.app.shared.web.MoneyDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/group-orders")
class GroupOrderController {

    private static final String STAFF = "hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER')";
    private static final Map<String, OrderAction> ACTIONS = Map.of("accept", OrderAction.ACCEPT, "reject", OrderAction.REJECT,
            "prepare", OrderAction.PREPARE, "ready", OrderAction.MARK_READY, "deliver", OrderAction.DELIVER, "cancel", OrderAction.CANCEL);

    record CreateRequest(@NotNull UUID vendorId, String title, Instant closesAt) {}
    record JoinRequest(@NotBlank String code) {}
    record InviteRequest(@NotNull UUID employeeId) {}
    record ItemRequest(@NotNull UUID itemId, @PositiveOrZero int quantity, List<UUID> optionIds) {}
    record MyItemsRequest(@NotNull List<@Valid ItemRequest> items) {}

    record LineResponse(UUID itemId, String name, MoneyDto unitPrice, int quantity, MoneyDto total, String options, List<UUID> optionIds) {}
    record MemberResponse(UUID employeeId, String employeeName, List<LineResponse> lines, MoneyDto itemsTotal, MoneyDto deliveryShare,
                          MoneyDto companySubsidy, MoneyDto employeePays, MoneyDto allowanceApplied, MoneyDto amountDueToOwner,
                          Instant paidToOwnerAt, MoneyDto paidToOwnerAmount) {}
    record GroupResponse(UUID me, UUID id, String title, String shareCode, UUID organizerId, String organizerName, UUID vendorId,
                         String vendorName, GroupOrderStatus status, boolean canAddItems, boolean canReduceItems, MoneyDto deliveryFee,
                         List<LineResponse> consolidated, List<MemberResponse> members, MoneyDto itemsTotal, MoneyDto companySubsidy,
                         MoneyDto employeesPay, Instant createdAt, Instant closesAt, Instant confirmedAt) {}
    record SendRequest(@NotBlank String text) {}
    record MessageResponse(UUID id, GroupMessageKind kind, UUID senderId, String senderName, String text, String payload, String status, Instant createdAt) {}
    record SummaryResponse(UUID id, String title, String vendorName, GroupOrderStatus status, String organizerName, int memberCount,
                           int itemCount, MoneyDto myPays, Instant createdAt, Instant closesAt, MoneyDto itemsTotal,
                           MoneyDto companySubsidy, MoneyDto employeesPay) {}

    private final GroupOrderApi groups;
    private final CompanyApi company;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    GroupOrderController(GroupOrderApi groups, CompanyApi company, org.springframework.jdbc.core.JdbcTemplate db) {
        this.groups = groups;
        this.company = company;
        this.db = db;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    GroupResponse create(@Valid @RequestBody CreateRequest r, @AuthenticationPrincipal Jwt jwt) {
        UUID me = employee(jwt).id();
        return response(me, groups.create(TenantContext.require(), me, r.vendorId(), r.title(),r.closesAt()));
    }

    /** From the details of an order the employee placed: share it so colleagues can add their own items. */
    @PostMapping("/from-order/{orderId}")
    @ResponseStatus(HttpStatus.CREATED)
    GroupResponse shareOrder(@PathVariable UUID orderId, @AuthenticationPrincipal Jwt jwt) {
        UUID me = employee(jwt).id();
        return response(me, groups.shareOrder(TenantContext.require(), me, orderId));
    }

    @PostMapping("/join")
    GroupResponse join(@Valid @RequestBody JoinRequest r, @AuthenticationPrincipal Jwt jwt) {
        UUID me = employee(jwt).id();
        return response(me, groups.join(TenantContext.require(), me, r.code()));
    }

    @GetMapping("/mine")
    List<SummaryResponse> mine(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "30") int size) {
        return groups.mine(TenantContext.require(), employee(jwt).id(), Math.max(page, 0), Math.min(Math.max(size, 1), 100)).stream()
                .map(GroupOrderController::summary).toList();
    }

    @GetMapping("/{id}")
    GroupResponse get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        UUID me = employee(jwt).id();
        GroupOrderView g = groups.find(TenantContext.require(), id).orElseThrow(() -> new NotFoundException("Shared order not found"));
        // Finance reads a shared order it has to settle: the allowance the company owes the organizer lives in that
        // order, and nobody should sign off a number they cannot open. Read only — every action stays with staff.
        boolean staff = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_COMPANY_ADMIN")
                || a.getAuthority().equals("ROLE_VENDOR_MANAGER") || a.getAuthority().equals("ROLE_FINANCE_ADMIN"));
        if (!staff && g.members().stream().noneMatch(m -> m.employeeId().equals(me))) throw new NotFoundException("Shared order not found");
        return response(me, g);
    }

    @GetMapping("/{id}/messages")
    List<MessageResponse> messages(@PathVariable UUID id, @RequestParam(required = false) Instant after, @AuthenticationPrincipal Jwt jwt) {
        return groups.messages(TenantContext.require(), employee(jwt).id(), id, after).stream().map(GroupOrderController::message).toList();
    }

    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    MessageResponse send(@PathVariable UUID id, @Valid @RequestBody SendRequest r, @AuthenticationPrincipal Jwt jwt) {
        return message(groups.sendMessage(TenantContext.require(), employee(jwt).id(), id, r.text()));
    }

    /** "Please add your items": a chat message and a notification to everyone who has not chosen anything yet. */
    @PostMapping("/{id}/nudge")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void nudge(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        groups.nudge(TenantContext.require(), employee(jwt).id(), id);
    }

    @PostMapping("/{id}/invite")
    GroupResponse invite(@PathVariable UUID id, @Valid @RequestBody InviteRequest r, @AuthenticationPrincipal Jwt jwt) {
        UUID me = employee(jwt).id();
        return response(me, groups.invite(TenantContext.require(), me, id, r.employeeId()));
    }

    @PutMapping("/{id}/my-items")
    GroupResponse setMyItems(@PathVariable UUID id, @Valid @RequestBody MyItemsRequest r, @AuthenticationPrincipal Jwt jwt) {
        UUID me = employee(jwt).id();
        return response(me, groups.setMyItems(TenantContext.require(), me, id, r.items().stream().map(i -> new OrderLineInput(i.itemId(), i.quantity(), i.optionIds())).toList()));
    }

    @PostMapping("/{id}/confirm")
    GroupResponse confirm(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        UUID me = employee(jwt).id();
        return response(me, groups.confirm(TenantContext.require(), me, id));
    }

    record PaymentModeRequest(@NotBlank String mode) {}
    record MemberDebt(UUID employeeId, String employeeName, java.math.BigDecimal cashShare, java.math.BigDecimal allowance,
                      boolean paidToOrganizer) {}
    record SettlementView(String paymentMode, java.math.BigDecimal total, java.math.BigDecimal organizerPaidToVendor,
                          java.math.BigDecimal companyPaysVendor, java.util.List<MemberDebt> members) {}

    /** Cash or deferred: who is out of pocket until the money lands. The organizer sets it before confirming. */
    @PutMapping("/{id}/payment-mode")
    GroupResponse setPaymentMode(@PathVariable UUID id, @Valid @RequestBody PaymentModeRequest r,
                                 @AuthenticationPrincipal Jwt jwt) {
        UUID tenant = TenantContext.require();
        UUID me = employee(jwt).id();
        String mode = r.mode().trim().toUpperCase();
        if (!java.util.List.of("CASH", "DEFERRED").contains(mode))
            throw new IllegalArgumentException("mode must be CASH or DEFERRED");
        int changed = db.update("update ordering.group_orders set payment_mode=? where tenant_id=? and id=? and organizer_id=? "
                + "and status not in ('CONFIRMED','CANCELLED')", mode, tenant, id, me);
        if (changed == 0) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "Only the organizer can choose how an unconfirmed order is paid");
        return response(me, groups.find(tenant, id).orElseThrow());
    }

    /** The money picture of a shared order: what each member owes the organizer, and who already handed it over. */
    @GetMapping("/{id}/settlement")
    SettlementView settlement(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        UUID tenant = TenantContext.require();
        UUID me = employee(jwt).id();
        groups.find(tenant, id).orElseThrow();
        String mode = db.query("select payment_mode from ordering.group_orders where tenant_id=? and id=?",
                (rs, n) -> rs.getString(1), tenant, id).stream().findFirst().orElse("DEFERRED");
        java.util.List<MemberDebt> members = db.query("""
                select e.id, e.full_name,
                       coalesce((select sum(l.amount) from ledger.ledger_entries l where l.tenant_id=g.tenant_id and l.order_id=g.id
                                  and l.employee_id=e.id and l.account='EMPLOYEE_RECEIVABLE'),0) cash_share,
                       coalesce((select sum(l.amount) from ledger.ledger_entries l where l.tenant_id=g.tenant_id and l.order_id=g.id
                                  and l.employee_id=e.id and l.account='COMPANY_SUBSIDY_EXPENSE'),0) allowance,
                       coalesce((select m2.paid_to_owner_at is not null from ordering.group_order_members m2
                                  where m2.group_order_id=g.id and m2.employee_id=e.id), false) paid
                  from ordering.group_order_members m
                  join ordering.group_orders g on g.id=m.group_order_id
                  join company.employees e on e.id=m.employee_id and e.tenant_id=g.tenant_id
                 where g.tenant_id=? and g.id=?
                 order by e.full_name
                """, (rs, n) -> new MemberDebt(rs.getObject(1, UUID.class), rs.getString(2), rs.getBigDecimal(3),
                rs.getBigDecimal(4), rs.getBoolean(5)), tenant, id);
        java.math.BigDecimal total = java.math.BigDecimal.ZERO, allowance = java.math.BigDecimal.ZERO;
        for (MemberDebt m : members) {
            total = total.add(m.cashShare() == null ? java.math.BigDecimal.ZERO : m.cashShare());
            allowance = allowance.add(m.allowance() == null ? java.math.BigDecimal.ZERO : m.allowance());
        }
        java.math.BigDecimal bill = total.add(allowance);
        return new SettlementView(mode, bill, "CASH".equals(mode) ? total : java.math.BigDecimal.ZERO,
                "CASH".equals(mode) ? allowance : bill, members);
    }

    /** The organizer records that a member handed over their share. Safe to press twice. */
    @PostMapping("/{id}/members/{employeeId}/paid")
    GroupResponse memberPaid(@PathVariable UUID id, @PathVariable UUID employeeId, @AuthenticationPrincipal Jwt jwt) {
        return response(TenantContext.require(), groups.markPaidToOwner(TenantContext.require(), employee(jwt).id(), id, employeeId));
    }

    @PostMapping("/{id}/cancel-mine")
    GroupResponse cancel(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        UUID me = employee(jwt).id();
        return response(me, groups.cancel(TenantContext.require(), me, id));
    }

    @GetMapping
    @PreAuthorize(STAFF)
    List<GroupResponse> all(@RequestParam(required = false) GroupOrderStatus status, @RequestParam(defaultValue = "0") int page,
                            @RequestParam(defaultValue = "30") int size, @AuthenticationPrincipal Jwt jwt) {
        UUID me = employee(jwt).id();
        return groups.forStaff(TenantContext.require(), status, Math.max(page, 0), Math.min(Math.max(size, 1), 100)).stream().map(g -> response(me, g)).toList();
    }

    /** Vendor manager or administrator: accept, reject, prepare, ready, deliver, cancel. */
    @PostMapping("/{id}/{action}")
    @PreAuthorize(STAFF)
    GroupResponse staffAction(@PathVariable UUID id, @PathVariable String action, @AuthenticationPrincipal Jwt jwt) {
        OrderAction a = ACTIONS.get(action);
        if (a == null) throw new NotFoundException("Unknown action");
        UUID me = employee(jwt).id();
        return response(me, groups.transition(TenantContext.require(), id, a, me));
    }

    private EmployeeView employee(Jwt jwt) {
        return company.findEmployeeByUser(TenantContext.require(), UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new NotFoundException("Employee profile not found"));
    }

    private static GroupResponse response(UUID me, GroupOrderView g) {
        return new GroupResponse(me, g.id(), g.title(), g.shareCode(), g.organizerId(), g.organizerName(), g.vendorId(), g.vendorName(), g.status(),
                g.canAddItems(), g.canReduceItems(), MoneyDto.of(g.deliveryFee()), g.consolidated().stream().map(GroupOrderController::line).toList(),
                g.members().stream().map(GroupOrderController::member).toList(), MoneyDto.of(g.itemsTotal()), MoneyDto.of(g.companySubsidy()),
                MoneyDto.of(g.employeesPay()), g.createdAt(),g.closesAt(), g.confirmedAt());
    }

    private static MemberResponse member(GroupMemberView m) {
        return new MemberResponse(m.employeeId(), m.employeeName(), m.lines().stream().map(GroupOrderController::line).toList(),
                MoneyDto.of(m.itemsTotal()), MoneyDto.of(m.deliveryShare()), MoneyDto.of(m.companySubsidy()), MoneyDto.of(m.employeePays()),
                MoneyDto.of(m.allowanceApplied()), MoneyDto.of(m.amountDueToOwner()), m.paidToOwnerAt(),
                m.paidToOwnerAmount() == null ? null : MoneyDto.of(m.paidToOwnerAmount()));
    }

    private static LineResponse line(OrderLineView l) {
        return new LineResponse(l.itemId(), l.name(), MoneyDto.of(l.unitPrice()), l.quantity(), MoneyDto.of(l.total()), l.options(), l.optionIds());
    }

    private static MessageResponse message(GroupMessageView m) {
        return new MessageResponse(m.id(), m.kind(), m.senderId(), m.senderName(), m.text(), m.payload(), m.status(), m.createdAt());
    }

    private static SummaryResponse summary(GroupOrderSummary s) {
        return new SummaryResponse(s.id(), s.title(), s.vendorName(), s.status(), s.organizerName(), s.memberCount(), s.itemCount(),
                MoneyDto.of(s.myPays()), s.createdAt(),s.closesAt(), MoneyDto.of(s.itemsTotal()), MoneyDto.of(s.companySubsidy()),
                MoneyDto.of(s.employeesPay()));
    }
}
