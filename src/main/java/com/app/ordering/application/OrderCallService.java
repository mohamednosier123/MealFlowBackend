package com.app.ordering.application;

import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.identity.Role;
import com.app.ordering.CallChannel;
import com.app.ordering.CallView;
import com.app.ordering.GroupMessageKind;
import com.app.ordering.GroupOrderStatus;
import com.app.ordering.OrderCallApi;
import com.app.ordering.OrderCallEvent;
import com.app.ordering.OrderStatus;
import com.app.ordering.domain.GroupMessage;
import com.app.ordering.domain.GroupMessageRepository;
import com.app.ordering.domain.GroupOrder;
import com.app.ordering.domain.GroupOrderRepository;
import com.app.ordering.domain.Order;
import com.app.ordering.domain.OrderCall;
import com.app.ordering.domain.OrderCallRepository;
import com.app.ordering.domain.OrderRepository;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorView;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Normal phone calls are made by the phone itself (the app only dials the vendor's number and remembers it). App calls use a call room on
 * Jitsi Meet (free, no account): the vendor's managers are notified and open the same room. The app never records any audio.
 */
@Service
@Transactional
class OrderCallService implements OrderCallApi {

    private static final String ROOM_HOST = "https://meet.jit.si/";

    private final OrderCallRepository calls;
    private final OrderRepository orders;
    private final GroupOrderRepository groups;
    private final GroupMessageRepository messages;
    private final VendorApi vendors;
    private final CompanyApi company;
    private final ApplicationEventPublisher events;

    OrderCallService(OrderCallRepository calls, OrderRepository orders, GroupOrderRepository groups, GroupMessageRepository messages,
                     VendorApi vendors, CompanyApi company, ApplicationEventPublisher events) {
        this.calls = calls;
        this.orders = orders;
        this.groups = groups;
        this.messages = messages;
        this.vendors = vendors;
        this.company = company;
        this.events = events;
    }

    private record Target(UUID vendorId, String vendorName) {}

    @Override
    public CallView start(UUID tenantId, UUID employeeId, String kind, UUID targetId, CallChannel channel) {
        Target target = target(tenantId, employeeId, kind, targetId);
        VendorView vendor = vendors.findVendor(tenantId, target.vendorId()).orElseThrow(() -> new NotFoundException("Vendor not found"));
        if (channel == CallChannel.PHONE && (vendor.phone() == null || vendor.phone().isBlank())) {
            throw new DomainException("NO_VENDOR_PHONE: this vendor has no phone number saved yet, use an app call or ask the administrator to add it");
        }
        boolean app = channel == CallChannel.APP;
        String room = app ? ROOM_HOST + "mealflow-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20) : null;
        OrderCall call = calls.save(new OrderCall(UUID.randomUUID(), tenantId, kind, targetId, vendor.id(), vendor.name(), employeeId, channel,
                app ? "RINGING" : "DIALED", room, null, null, null, Instant.now(), null, null));
        if (app) {
            events.publishEvent(new OrderCallEvent(tenantId, call.id(), OrderCallEvent.Type.RINGING, kind, targetId, employeeId, name(tenantId, employeeId),
                    vendor.name(), null, null, List.of()));
        }
        return view(tenantId, call, vendor.phone());
    }

    @Override
    public CallView answer(UUID tenantId, UUID staffEmployeeId, UUID callId) {
        OrderCall call = load(tenantId, callId);
        if (call.channel() != CallChannel.APP) throw new ConflictException("NOT_AN_APP_CALL: this call was made by phone");
        if (call.status().equals("ENDED")) throw new ConflictException("CALL_ENDED: the caller already ended this call");
        return view(tenantId, calls.save(call.withStatus("ANSWERED", Instant.now(), null)), null);
    }

    @Override
    public CallView end(UUID tenantId, UUID employeeId, UUID callId) {
        OrderCall call = load(tenantId, callId);
        if (!call.callerId().equals(employeeId) && !isVendorManager(tenantId, employeeId)) throw new NotFoundException("Call not found");
        return view(tenantId, calls.save(call.status().equals("ENDED") ? call : call.withStatus("ENDED", null, Instant.now())), null);
    }

    @Override
    public CallView recordOutcome(UUID tenantId, UUID employeeId, UUID callId, String note, String outcome, Integer etaMinutes) {
        OrderCall call = load(tenantId, callId);
        if (!call.callerId().equals(employeeId)) throw new NotFoundException("Call not found");
        String clean = note == null ? "" : note.trim();
        OrderCall saved = calls.save((call.status().equals("ENDED") ? call : call.withStatus("ENDED", null, Instant.now()))
                .withOutcome(outcome, etaMinutes, clean.length() > 1000 ? clean.substring(0, 1000) : clean));

        // On a shared order everyone sees what the vendor said, in the chat and as a notification.
        List<UUID> others = List.of();
        if (saved.targetKind().equals("GROUP")) {
            messages.save(new GroupMessage(UUID.randomUUID(), tenantId, saved.targetId(), GroupMessageKind.CALL_NOTE, employeeId, clean,
                    etaMinutes == null ? "" : String.valueOf(etaMinutes), outcome, Instant.now()));
            others = groups.findById(tenantId, saved.targetId()).map(g -> g.members().stream().map(GroupOrder.Member::employeeId).filter(id -> !id.equals(employeeId)).toList()).orElse(List.of());
        }
        events.publishEvent(new OrderCallEvent(tenantId, saved.id(), OrderCallEvent.Type.OUTCOME, saved.targetKind(), saved.targetId(), employeeId,
                name(tenantId, employeeId), saved.vendorName(), outcome, etaMinutes, others));
        return view(tenantId, saved, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CallView> find(UUID tenantId, UUID callId) { return calls.findById(tenantId, callId).map(c -> view(tenantId, c, null)); }

    @Override
    @Transactional(readOnly = true)
    public List<CallView> forTarget(UUID tenantId, String kind, UUID targetId) {
        return calls.findByTarget(tenantId, kind, targetId).stream().map(c -> view(tenantId, c, null)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Integer> latestEta(UUID tenantId, String kind, UUID targetId) {
        return calls.findByTarget(tenantId, kind, targetId).stream().map(OrderCall::etaMinutes).filter(e -> e != null).findFirst();
    }

    // ------------------------------------------------------------------ helpers

    private Target target(UUID tenantId, UUID employeeId, String kind, UUID targetId) {
        if (kind.equals("ORDER")) {
            Order o = orders.findById(tenantId, targetId).orElseThrow(() -> new NotFoundException("Order not found"));
            if (!o.employeeId().equals(employeeId)) throw new NotFoundException("Order not found");
            if (o.status() == OrderStatus.CANCELLED || o.status() == OrderStatus.REJECTED || o.status() == OrderStatus.SHARED) {
                throw new ConflictException("ORDER_NOT_ACTIVE: the order is " + o.status());
            }
            return new Target(o.vendorId(), o.vendorName());
        }
        GroupOrder g = groups.findById(tenantId, targetId).orElseThrow(() -> new NotFoundException("Shared order not found"));
        if (!g.isMember(employeeId)) throw new NotFoundException("Shared order not found");
        if (g.status() == GroupOrderStatus.CANCELLED || g.status() == GroupOrderStatus.REJECTED) throw new ConflictException("ORDER_NOT_ACTIVE: the order is " + g.status());
        return new Target(g.vendorId(), g.vendorName());
    }

    private OrderCall load(UUID tenantId, UUID callId) { return calls.findById(tenantId, callId).orElseThrow(() -> new NotFoundException("Call not found")); }

    private boolean isVendorManager(UUID tenantId, UUID employeeId) {
        return company.employeesWithRole(tenantId, Role.VENDOR_MANAGER).stream().anyMatch(e -> e.id().equals(employeeId));
    }

    private String name(UUID tenantId, UUID employeeId) { return company.findEmployee(tenantId, employeeId).map(EmployeeView::fullName).orElse(""); }

    private CallView view(UUID tenantId, OrderCall c, String phone) {
        return new CallView(c.id(), c.targetKind(), c.targetId(), c.channel(), c.status(), c.roomUrl(), phone, c.vendorName(), name(tenantId, c.callerId()),
                c.outcome(), c.etaMinutes(), c.note(), c.createdAt(), c.answeredAt(), c.endedAt());
    }
}
