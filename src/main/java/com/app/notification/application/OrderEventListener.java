package com.app.notification.application;

import com.app.company.CompanyApi;
import com.app.vendor.VendorApi;
import com.app.inventory.InventoryLowStockEvent;
import com.app.company.EmployeeView;
import com.app.identity.Role;
import com.app.notification.NotificationType;
import com.app.ordering.GroupOrderEvent;
import com.app.ordering.OrderCallEvent;
import com.app.ordering.OrderLineView;
import com.app.ordering.OrderStatusChanged;
import com.app.ordering.OrderView;
import com.app.ordering.OrderingApi;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Turns what happens to orders into notifications. It runs after the order's transaction committed, in its own transaction,
 * so a notification problem can never undo an order, and nobody is notified about something that was rolled back.
 */
@Component
class OrderEventListener {

    private final NotificationDispatcher dispatcher;
    private final OrderingApi ordering;
    private final CompanyApi company;
    private final VendorApi vendors;

    OrderEventListener(NotificationDispatcher dispatcher, OrderingApi ordering, CompanyApi company,VendorApi vendors) {
        this.dispatcher = dispatcher;
        this.ordering = ordering;
        this.company = company;
        this.vendors=vendors;
    }

    /** An individual order: the vendor is told when it arrives, the employee at every later stage. */
    @ApplicationModuleListener
    void on(OrderStatusChanged e) {
        OrderView order = ordering.findOrder(e.tenantId(), e.orderId()).orElse(null);
        if (order == null) return;
        Map<String, String> params = new HashMap<>();
        vendorNames(params, e.tenantId(), order.vendorId(), order.vendorName());
        params.put("title", "");
        params.put("status", e.status().name());
        // A refusal or a cancellation carries what the restaurant said with it: the employee reads the reason, not just
        // the state.
        params.put("detail", order.cancellationReason() == null ? "" : order.cancellationReason());
        if (e.status() == com.app.ordering.OrderStatus.SUBMITTED) {
            params.put("actor", order.employeeName());
            params.put("detail", lines(order.lines()));
            dispatcher.notify(e.tenantId(), vendorManagers(e.tenantId()), NotificationType.VENDOR_NEW_ORDER, params, "VENDOR_ORDER", order.id().toString(), e.actorId());
        } else {
            dispatcher.notify(e.tenantId(), List.of(e.employeeId()), NotificationType.ORDER_STATUS, params, "ORDER", order.id().toString(), e.actorId());
        }
    }

    /** The restaurant has not answered yet: one reminder, before the order is taken back. */
    @ApplicationModuleListener
    void on(com.app.ordering.OrderResponseReminder e) {
        OrderView order = ordering.findOrder(e.tenantId(), e.orderId()).orElse(null);
        if (order == null) return;
        Map<String, String> params = new HashMap<>();
        vendorNames(params, e.tenantId(), order.vendorId(), order.vendorName());
        params.put("title", "");
        params.put("actor", order.employeeName());
        params.put("detail", lines(order.lines()));
        dispatcher.notify(e.tenantId(), vendorManagers(e.tenantId()), NotificationType.VENDOR_ORDER_REMINDER, params,
                "VENDOR_ORDER", order.id().toString(), null);
    }

    /** An app call reaches the vendor's managers; the other people on a shared order hear what the vendor said. */
    @ApplicationModuleListener
    void on(OrderCallEvent e) {
        Map<String, String> params = new HashMap<>();
        params.put("actor", e.callerName());
        params.put("vendor", e.vendorName());
        params.put("outcome", e.outcome() == null ? "" : e.outcome());
        params.put("eta", e.etaMinutes() == null ? "" : String.valueOf(e.etaMinutes()));
        if (e.type() == OrderCallEvent.Type.RINGING) {
            dispatcher.notify(e.tenantId(), vendorManagers(e.tenantId()), NotificationType.VENDOR_CALL, params, "CALL", e.callId().toString(), e.callerId());
        } else {
            dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.CALL_OUTCOME, params, "GROUP_CHAT", e.targetId().toString(), e.callerId());
        }
    }

    @ApplicationModuleListener
    void on(GroupOrderEvent e) {
        Map<String, String> params = new HashMap<>();
        params.put("actor", e.actorName() == null ? "" : e.actorName());
        params.put("title", e.title());
        params.put("vendor", e.vendorName());
        params.put("detail", e.detail() == null ? "" : e.detail());
        params.put("status", e.status().name());
        String id = e.groupOrderId().toString();
        switch (e.type()) {
            case INVITED -> dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.GROUP_INVITED, params, "GROUP_ORDER", id, e.actorId());
            case JOINED -> dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.GROUP_JOINED, params, "GROUP_ORDER", id, e.actorId());
            case NUDGE -> dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.GROUP_NUDGE, params, "GROUP_ORDER", id, e.actorId());
            case MESSAGE -> dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.GROUP_MESSAGE, params, "GROUP_CHAT", id, e.actorId());
            case STATUS -> dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.GROUP_STATUS, params, "GROUP_ORDER", id, e.actorId());
            case ITEMS_CHANGED -> {
                dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.GROUP_ITEMS_CHANGED, params, "GROUP_ORDER", id, e.actorId());
                if (e.notifyVendors()) dispatcher.notify(e.tenantId(), vendorManagers(e.tenantId()), NotificationType.VENDOR_ORDER_UPDATED, params, "VENDOR_GROUP", id, e.actorId());
            }
            case CONFIRMED -> {
                dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.GROUP_CONFIRMED, params, "GROUP_ORDER", id, e.actorId());
                if (e.notifyVendors()) dispatcher.notify(e.tenantId(), vendorManagers(e.tenantId()), NotificationType.VENDOR_NEW_ORDER, params, "VENDOR_GROUP", id, e.actorId());
            }
        }
    }


    @ApplicationModuleListener
    void on(InventoryLowStockEvent e){
        String vendor=vendors.findVendor(e.tenantId(),e.vendorId()).map(v->v.name()).orElse("Vendor");
        Map<String,String> params=new HashMap<>();
        params.put("vendor",vendor);
        params.put("title",e.itemName());
        params.put("detail",e.available().stripTrailingZeros().toPlainString()+" "+e.unit()+" (threshold "+e.threshold().stripTrailingZeros().toPlainString()+")");
        List<UUID> recipients=java.util.stream.Stream.concat(
            company.employeesWithRole(e.tenantId(),Role.VENDOR_MANAGER).stream(),
            company.employeesWithRole(e.tenantId(),Role.COMPANY_ADMIN).stream())
            .map(EmployeeView::id).distinct().toList();
        dispatcher.notify(e.tenantId(),recipients,NotificationType.LOW_STOCK,params,"STOCK_ITEM",e.stockItemId().toString());
    }

    /** The supplier's name in the reader's language, beside the one the order carries. */
    private void vendorNames(Map<String, String> params, UUID tenantId, UUID vendorId, String fallback) {
        String ar = fallback, en = fallback;
        var vendor = vendorId == null ? java.util.Optional.<com.app.vendor.VendorView>empty() : vendors.findVendor(tenantId, vendorId);
        if (vendor.isPresent()) {
            var v = vendor.get();
            if (v.nameAr() != null && !v.nameAr().isBlank()) ar = v.nameAr();
            if (v.nameEn() != null && !v.nameEn().isBlank()) en = v.nameEn();
        }
        params.put("vendor", ar == null ? "" : ar);
        params.put("vendorEn", en == null ? "" : en);
    }

    private List<UUID> vendorManagers(UUID tenantId) {
        return company.employeesWithRole(tenantId, Role.VENDOR_MANAGER).stream().map(EmployeeView::id).toList();
    }

    private static String lines(List<OrderLineView> lines) {
        return lines.stream().map(l -> l.quantity() + "× " + l.name()).collect(Collectors.joining(", "));
    }
}
