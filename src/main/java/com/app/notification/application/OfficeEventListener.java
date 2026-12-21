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
        dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.OFFICE_UPDATE, e.params(), e.targetType(), e.targetId());
    }
}
