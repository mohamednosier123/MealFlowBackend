package com.app.notification.application;

import com.app.gifts.GiftNotification;
import com.app.notification.NotificationType;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Gift campaign messages (a quote to approve, a campaign approved, gifts handed out) use the same in-app and push notifications. */
@Component
class GiftEventListener {

    private final NotificationDispatcher dispatcher;

    GiftEventListener(NotificationDispatcher dispatcher) { this.dispatcher = dispatcher; }

    @ApplicationModuleListener
    void on(GiftNotification e) {
        dispatcher.notify(e.tenantId(), e.recipients(), NotificationType.OFFICE_UPDATE, e.params(), e.targetType(), e.targetId(), e.actorId());
    }
}
