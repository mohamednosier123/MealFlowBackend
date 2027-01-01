package com.app.notification.application;

import com.app.notification.NotificationType;
import com.app.notification.domain.Device;
import com.app.notification.domain.DeviceRepository;
import com.app.notification.domain.Notification;
import com.app.notification.domain.NotificationRepository;
import com.app.notification.domain.NotificationTemplates;
import com.app.notification.domain.PushSender;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Creates the in-app notification for each person in their own language, then pushes it to their phones. */
@Component
public class NotificationDispatcher {

    private final NotificationRepository notifications;
    private final DeviceRepository devices;
    private final PushSender push;
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    NotificationDispatcher(NotificationRepository notifications, DeviceRepository devices, PushSender push, JdbcTemplate db,ObjectMapper mapper) {
        this.notifications = notifications;
        this.devices = devices;
        this.push = push;
        this.db = db;
        this.mapper=mapper;
    }

    public void notify(UUID tenantId, Collection<UUID> recipients, NotificationType type, Map<String, String> params, String targetType, String targetId) {
        notify(tenantId, recipients, type, params, targetType, targetId, null);
    }

    /**
     * The one rule every notification passes through: the person who did the thing is not told about it. A notification
     * is for whoever needs to know or act next, so the actor is dropped from the recipients here, once, instead of being
     * remembered at each call site.
     */
    public void notify(UUID tenantId, Collection<UUID> recipients, NotificationType type, Map<String, String> params,
                       String targetType, String targetId, UUID actorId) {
        List<UUID> people = new LinkedHashSet<>(recipients).stream().filter(id -> id != null && !id.equals(actorId)).toList();
        if (people.isEmpty()) return;
        Map<UUID, List<Device>> byPerson = devices.findByEmployees(tenantId, people).stream().collect(Collectors.groupingBy(Device::employeeId));
        for (UUID person : people) {
            List<Device> phones = byPerson.getOrDefault(person, List.of());
            // The person's own language, remembered from the app, not the language of whichever phone happens to be
            // registered: someone who reads Arabic should not get English because their phone is not registered yet.
            String language = phones.isEmpty() ? languageOf(tenantId, person) : phones.get(0).language();
            if (language == null || language.isBlank()) language = "ar";
            var text = NotificationTemplates.render(type, language, params);
            var preferences=db.query("select push_enabled,in_app_enabled from notification_preferences where tenant_id=? and employee_id=? and category=?",
                    (rs,n)->new boolean[]{rs.getBoolean(1),rs.getBoolean(2)},tenantId,person,type.name());
            boolean pushEnabled=preferences.isEmpty()||preferences.get(0)[0];
            boolean inAppEnabled=preferences.isEmpty()||preferences.get(0)[1];
            UUID notificationId = UUID.randomUUID();
            if(inAppEnabled) notifications.save(new Notification(notificationId, tenantId, person, type.name(), text.title(), text.body(), targetType, targetId, false, Instant.now()));
            if (pushEnabled && !phones.isEmpty()) {
                Map<String,String> data=Map.of("notificationId",notificationId.toString(),"type",type.name(),
                    "title",text.title(),"body",text.body(),"targetType",targetType==null?"":targetType,
                    "targetId",targetId==null?"":targetId);
                final String payload;
                try { payload=mapper.writeValueAsString(data); }
                catch (JacksonException e) { throw new IllegalStateException("Could not serialize push notification",e); }
                db.update("insert into notification_push_outbox(id,tenant_id,employee_id,title,body,data) values(?,?,?,?,?,cast(? as jsonb))",
                    UUID.randomUUID(),tenantId,person,text.title(),text.body(),payload);
            }
        }
    }

    /** The language this person last told us; Arabic when nobody has told us yet, because that is what this product speaks. */
    private String languageOf(UUID tenantId, UUID person) {
        return db.query("select language from notification.employee_language where tenant_id=? and employee_id=?",
                (rs, n) -> rs.getString(1), tenantId, person).stream().findFirst().orElse("ar");
    }
}
