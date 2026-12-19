package com.app.ordering.api;

import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.ordering.CallChannel;
import com.app.ordering.CallView;
import com.app.ordering.GroupOrderApi;
import com.app.ordering.OrderCallApi;
import com.app.ordering.OrderingApi;
import com.app.shared.NotFoundException;
import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Speeding an order up: call the vendor by phone (the app dials) or in the app, and later record what the vendor said. */
@RestController
@RequestMapping("/api/v1")
class CallController {

    record StartRequest(@NotNull CallChannel channel) {}

    private final OrderCallApi calls;
    private final OrderingApi orders;
    private final GroupOrderApi groups;
    private final CompanyApi company;

    CallController(OrderCallApi calls, OrderingApi orders, GroupOrderApi groups, CompanyApi company) {
        this.calls = calls;
        this.orders = orders;
        this.groups = groups;
        this.company = company;
    }

    @PostMapping("/orders/{id}/calls")
    @ResponseStatus(HttpStatus.CREATED)
    CallView startForOrder(@PathVariable UUID id, @Valid @RequestBody StartRequest r, @AuthenticationPrincipal Jwt jwt) {
        return calls.start(TenantContext.require(), employee(jwt).id(), "ORDER", id, r.channel());
    }

    @PostMapping("/group-orders/{id}/calls")
    @ResponseStatus(HttpStatus.CREATED)
    CallView startForGroup(@PathVariable UUID id, @Valid @RequestBody StartRequest r, @AuthenticationPrincipal Jwt jwt) {
        return calls.start(TenantContext.require(), employee(jwt).id(), "GROUP", id, r.channel());
    }

    @GetMapping("/orders/{id}/calls")
    List<CallView> forOrder(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        UUID tenant = TenantContext.require();
        UUID me = employee(jwt).id();
        var order = orders.findOrder(tenant, id).orElseThrow(() -> new NotFoundException("Order not found"));
        if (!order.employeeId().equals(me) && !staff(auth)) throw new NotFoundException("Order not found");
        return calls.forTarget(tenant, "ORDER", id);
    }

    @GetMapping("/group-orders/{id}/calls")
    List<CallView> forGroup(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        UUID tenant = TenantContext.require();
        UUID me = employee(jwt).id();
        var group = groups.find(tenant, id).orElseThrow(() -> new NotFoundException("Shared order not found"));
        if (group.members().stream().noneMatch(m -> m.employeeId().equals(me)) && !staff(auth)) throw new NotFoundException("Shared order not found");
        return calls.forTarget(tenant, "GROUP", id);
    }

    @GetMapping("/calls/{id}")
    CallView get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        CallView c = calls.find(TenantContext.require(), id).orElseThrow(() -> new NotFoundException("Call not found"));
        if (!staff(auth) && !c.callerName().equals(employee(jwt).fullName())) throw new NotFoundException("Call not found");
        return c;
    }

    /** The vendor's manager picks up an app call and gets the room to join. */
    @PostMapping("/calls/{id}/answer")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER')")
    CallView answer(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return calls.answer(TenantContext.require(), employee(jwt).id(), id);
    }

    @PostMapping("/calls/{id}/end")
    CallView end(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return calls.end(TenantContext.require(), employee(jwt).id(), id);
    }

    private static boolean staff(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_COMPANY_ADMIN") || a.getAuthority().equals("ROLE_VENDOR_MANAGER"));
    }

    private EmployeeView employee(Jwt jwt) {
        return company.findEmployeeByUser(TenantContext.require(), UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new NotFoundException("Employee profile not found"));
    }
}
