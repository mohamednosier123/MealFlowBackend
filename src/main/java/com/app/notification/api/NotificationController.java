package com.app.notification.api;

import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.notification.NotificationApi;
import com.app.notification.NotificationView;
import com.app.shared.NotFoundException;
import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class NotificationController {

    record DeviceRequest(@NotBlank String token, String platform, String language) {}
    record UnreadResponse(long count) {}

    private final NotificationApi notifications;
    private final CompanyApi company;
    private final JdbcTemplate db;

    NotificationController(NotificationApi notifications, CompanyApi company, JdbcTemplate db) {
        this.notifications = notifications;
        this.company = company;
        this.db = db;
    }
    record PreferenceView(String category, boolean pushEnabled, boolean inAppEnabled) {}
    record PreferenceRequest(@NotBlank String category, boolean pushEnabled, boolean inAppEnabled) {}

    @GetMapping("/me/notification-preferences")
    List<PreferenceView> preferences(@AuthenticationPrincipal Jwt jwt) {
        if (jwt.getClaimAsStringList("roles") != null && jwt.getClaimAsStringList("roles").contains("DRIVER")) return List.of();
        EmployeeView e=employee(jwt);
        return java.util.Arrays.stream(com.app.notification.NotificationType.values()).map(type -> {
            var saved=db.query("select push_enabled,in_app_enabled from notification_preferences where tenant_id=? and employee_id=? and category=?",
                (rs,n)->new boolean[]{rs.getBoolean(1),rs.getBoolean(2)},TenantContext.require(),e.id(),type.name());
            return saved.isEmpty()?new PreferenceView(type.name(),true,true):new PreferenceView(type.name(),saved.get(0)[0],saved.get(0)[1]);
        }).toList();
    }

    @PutMapping("/me/notification-preferences")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updatePreference(@Valid @RequestBody PreferenceRequest r,@AuthenticationPrincipal Jwt jwt) {
        EmployeeView e=employee(jwt);
        try { com.app.notification.NotificationType.valueOf(r.category()); }
        catch (IllegalArgumentException ex) { throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"Unknown notification category"); }
        db.update("insert into notification_preferences(id,tenant_id,employee_id,category,push_enabled,in_app_enabled) values(?,?,?,?,?,?) on conflict(tenant_id,employee_id,category) do update set push_enabled=excluded.push_enabled,in_app_enabled=excluded.in_app_enabled,updated_at=now()",
            UUID.randomUUID(),TenantContext.require(),e.id(),r.category(),r.pushEnabled(),r.inAppEnabled());
    }

    @GetMapping("/notifications")
    List<NotificationView> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "30") int size) {
        return notifications.list(TenantContext.require(), employee(jwt).id(), Math.max(page, 0), Math.min(Math.max(size, 1), 100));
    }

    @GetMapping("/notifications/unread-count")
    UnreadResponse unread(@AuthenticationPrincipal Jwt jwt) {
        return new UnreadResponse(notifications.unreadCount(TenantContext.require(), employee(jwt).id()));
    }

    @PostMapping("/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        notifications.markRead(TenantContext.require(), employee(jwt).id(), id);
    }

    @PostMapping("/notifications/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void readAll(@AuthenticationPrincipal Jwt jwt) {
        notifications.markAllRead(TenantContext.require(), employee(jwt).id());
    }

    /** The app calls this after sign-in and whenever Firebase gives it a new token, together with the language the person chose. */
    @PutMapping("/me/device")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void register(@Valid @RequestBody DeviceRequest r, @AuthenticationPrincipal Jwt jwt) {
        notifications.registerDevice(TenantContext.require(), employee(jwt).id(), r.token(), r.platform(), r.language());
    }

    @DeleteMapping("/me/device")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unregister(@RequestParam String token) {
        notifications.unregisterDevice(token);
    }

    private EmployeeView employee(Jwt jwt) {
        return company.findEmployeeByUser(TenantContext.require(), UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new NotFoundException("Employee profile not found"));
    }
}
