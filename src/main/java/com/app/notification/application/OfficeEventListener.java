package com.app.notification.application;

import com.app.notification.NotificationType;
import com.app.office.OfficeNotification;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Office Services messages (orders, price quotations, payments, low stock) use the same in-app and push notifications as everything else. */
@Component
class OfficeEventListener {

    private final NotificationDispatcher dispatcher;

    OfficeEventListener(NotificationDispatcher dispatcher) { this.dispatcher = dispatcher; }

    @ApplicationModuleListener
    void on(OfficeNotification e) {
        // The event says what it is: an order's state change is an order status, not an office memo, so it is worded
        // once and the same way as a restaurant order.
        NotificationType type = NotificationType.OFFICE_UPDATE;
        if (e.type() != null && !e.type().isBlank()) {
            try { type = NotificationType.valueOf(e.type()); }
            catch (IllegalArgumentException unknown) { type = NotificationType.OFFICE_UPDATE; }
        }
        dispatcher.notify(e.tenantId(), e.recipients(), type, e.params(), e.targetType(), e.targetId(), e.actorId());
    }
}
