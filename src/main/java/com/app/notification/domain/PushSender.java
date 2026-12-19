package com.app.notification.domain;

import java.util.Collection;
import java.util.Map;

/** Delivers a message to phones (Firebase Cloud Messaging in production). Failures are logged and never break the business action. */
public interface PushSender {
    void send(Collection<Device> devices, String title, String body, Map<String, String> data);
}
