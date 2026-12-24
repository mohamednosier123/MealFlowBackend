package com.app.ordering.infrastructure;

import com.app.company.CompanyApi;
import com.app.company.DemoTenantSeeded;
import com.app.identity.IdentityApi;
import com.app.ordering.OrderAction;
import com.app.ordering.OrderLineInput;
import com.app.ordering.OrderStatus;
import com.app.ordering.OrderView;
import com.app.ordering.OrderingApi;
import com.app.ordering.PlaceOrderCommand;
import com.app.vendor.MenuItemView;
import com.app.vendor.VendorApi;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Demo orders so the vendor and driver screens have something to work on from the first minute: one order waiting for the restaurant to accept,
 * and one already READY, waiting for a driver to be assigned. Dev profile only; running again changes nothing (fixed idempotency keys).
 */
@Component
@Profile("dev")
class DevOrderSeeder {

    private final OrderingApi orders;
    private final VendorApi vendors;
    private final IdentityApi identity;
    private final CompanyApi company;

    DevOrderSeeder(OrderingApi orders, VendorApi vendors, IdentityApi identity, CompanyApi company) {
        this.orders = orders;
        this.vendors = vendors;
        this.identity = identity;
        this.company = company;
    }

    @EventListener
    @Order(50)
    void on(DemoTenantSeeded event) {
        UUID t = event.tenantId();
        Optional<UUID> employee = employeeId(t, "employee@demo.local"), manager = employeeId(t, "vendor@demo.local");
        var beshendy = vendors.listVendors(t).stream().filter(v -> v.name().toLowerCase().contains("beshendy")).findFirst();
        if (employee.isEmpty() || manager.isEmpty() || beshendy.isEmpty()) return;
        List<MenuItemView> items = vendors.getMenu(t, beshendy.get().id()).categories().stream().flatMap(c -> c.items().stream()).toList();
        if (items.size() < 2) return;
        try {
            OrderView waiting = orders.placeOrder(t, employee.get(), new PlaceOrderCommand(beshendy.get().id(), List.of(new OrderLineInput(items.get(0).id(), 2)), "Demo: waiting for the restaurant"), "demo-order-new");
            OrderView ready = orders.placeOrder(t, employee.get(), new PlaceOrderCommand(beshendy.get().id(), List.of(new OrderLineInput(items.get(1).id(), 1), new OrderLineInput(items.get(0).id(), 1)), "Demo: ready, needs a driver"), "demo-order-ready");
            if (ready.status() == OrderStatus.SUBMITTED) {
                for (OrderAction a : List.of(OrderAction.ACCEPT, OrderAction.PREPARE, OrderAction.MARK_READY)) orders.transition(t, ready.id(), a, manager.get());
            }
        } catch (RuntimeException e) {
            // demo data is a convenience: never stop the application from starting because of it
        }
    }

    private Optional<UUID> employeeId(UUID tenant, String email) {
        return identity.findByEmail(email).flatMap(u -> company.findEmployeeByUser(tenant, u.id())).map(e -> e.id());
    }
}
