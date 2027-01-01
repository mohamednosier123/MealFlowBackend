package com.app.notification.application;

import com.app.delivery.OfficeLocationMissing;
import com.app.notification.NotificationType;
import java.util.Map;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Delivery says what happened; telling the administrators about it is this module's job, not delivery's. */
@Component
class DeliveryEventListener {

    private final NotificationDispatcher dispatcher;

    DeliveryEventListener(NotificationDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @ApplicationModuleListener
    void on(OfficeLocationMissing e) {
        dispatcher.notify(e.tenantId(), e.adminIds(), NotificationType.OFFICE_LOCATION_MISSING, Map.of(), "DELIVERY_DESTINATION", null);
    }
}
