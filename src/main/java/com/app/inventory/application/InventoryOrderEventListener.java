package com.app.inventory.application;

import com.app.ordering.OrderStatus;
import com.app.ordering.OrderStatusChanged;
import com.app.ordering.OrderingApi;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Keeps inventory reservations in the same transaction as order placement and status changes. */
@Component
class InventoryOrderEventListener {
    private final InventoryService inventory;
    private final OrderingApi orders;

    InventoryOrderEventListener(InventoryService inventory, OrderingApi orders) {
        this.inventory = inventory;
        this.orders = orders;
    }

    @EventListener
    void onOrderStatusChanged(OrderStatusChanged event) {
        if (event.status() == OrderStatus.SUBMITTED) {
            orders.findOrder(event.tenantId(), event.orderId())
                    .ifPresent(order -> inventory.reserveForOrder(event.tenantId(), order));
        } else {
            inventory.applyOrderStatus(event.tenantId(), event.orderId(), event.status());
        }
    }
}
