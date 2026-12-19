package com.app.notification.infrastructure;

import com.app.notification.domain.Device;
import com.app.notification.domain.PushSender;
import java.util.Collection;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Used until Firebase is configured (app.push.fcm.enabled=false): the in-app notifications still work, push is only logged. */
@Component
@ConditionalOnProperty(name = "app.push.fcm.enabled", havingValue = "false", matchIfMissing = true)
class LoggingPushSender implements PushSender {
    private static final Logger log = LoggerFactory.getLogger(LoggingPushSender.class);

    @Override
    public void send(Collection<Device> devices, String title, String body, Map<String, String> data) {
        log.info("Push (not sent, FCM disabled) to {} device(s): {} - {}", devices.size(), title, body);
    }
}
