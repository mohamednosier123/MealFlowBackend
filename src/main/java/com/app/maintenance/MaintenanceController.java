package com.app.maintenance;

import com.app.audit.AuditService;
import com.app.shared.ConflictException;
import com.app.shared.NotFoundException;
import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Maintenance for the company: a procurement flow, not a help desk. An administrator raises the request, a tradesman
 * quotes, the administrator approves, the visit happens, an office boy confirms it with a photo, and the vendor is paid.
 * Nothing here is visible to employees.
 */
@RestController
@RequestMapping("/api/v1/maintenance")
// any employee may raise a request and follow their own; the steps after the request stay with the admin and the office boy
@PreAuthorize("hasAnyRole('EMPLOYEE','COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN','OFFICE_PROVIDER')")
class MaintenanceController {

    record CreateRequest(@NotBlank @Size(max = 160) String title, @Size(max = 800) String description, @Size(max = 500) String photoUrl,
                         UUID locationId, @Size(max = 300) String locationNote) {}
    record VendorRequest(@NotBlank @Size(max = 160) String vendorName) {}
    record QuoteRequest(@NotNull @PositiveOrZero BigDecimal amount, @Size(max = 300) String note) {}
    record ScheduleRequest(@NotNull OffsetDateTime at) {}
    record CompleteRequest(@Size(max = 500) String photoUrl) {}
    record ReasonRequest(@Size(max = 300) String reason) {}
    record EventView(String from, String to, OffsetDateTime at, String note) {}
    record RequestView(UUID id, String title, String description, String photoUrl, UUID locationId, String locationName, String locationNote,
                       String vendorName, String status, BigDecimal quoteAmount, String quoteNote, OffsetDateTime scheduledAt,
                       OffsetDateTime completedAt, String completionPhotoUrl, OffsetDateTime paidAt, String rejectReason,
                       OffsetDateTime createdAt, List<EventView> events) {}

    private static final String SELECT = "select m.id,m.title,m.description,m.photo_url,m.location_id,l.name,m.location_note,m.vendor_name,m.status,m.quote_amount,m.quote_note,"
            + "m.scheduled_at,m.completed_at,m.completion_photo_url,m.paid_at,m.reject_reason,m.created_at "
            + "from maintenance.requests m left join office.locations l on l.id=m.location_id ";

    /** Who may move a request from one state to another. The office boy only confirms the work, never the money. */
    private static final Map<String, Map<String, List<String>>> FLOW = Map.of(
            "REQUESTED", Map.of("QUOTED", List.of("ADMIN"), "REJECTED", List.of("ADMIN"), "CANCELLED", List.of("ADMIN")),
            "QUOTED", Map.of("APPROVED", List.of("ADMIN"), "QUOTED", List.of("ADMIN"), "REJECTED", List.of("ADMIN"), "CANCELLED", List.of("ADMIN")),
            "APPROVED", Map.of("SCHEDULED", List.of("ADMIN"), "CANCELLED", List.of("ADMIN")),
            "SCHEDULED", Map.of("DONE", List.of("ADMIN", "PROVIDER"), "CANCELLED", List.of("ADMIN")),
            "DONE", Map.of("CONFIRMED", List.of("ADMIN")),
            "CONFIRMED", Map.of("PAID", List.of("ADMIN")));

    private final JdbcTemplate db;
    private final AuditService audit;

    MaintenanceController(JdbcTemplate db, AuditService audit) { this.db = db; this.audit = audit; }

    @PostMapping("/requests") @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    @Transactional
    RequestView create(@Valid @RequestBody CreateRequest r, Authentication auth) {
        UUID tenant = TenantContext.require();
        if (r.locationId() != null) {
            Integer n = db.queryForObject("select count(*) from office.locations where tenant_id=? and id=?", Integer.class, tenant, r.locationId());
            if (n == null || n == 0) throw new NotFoundException("Location not found");
        }
        UUID id = UUID.randomUUID();
        db.update("insert into maintenance.requests(id,tenant_id,title,description,photo_url,location_id,location_note,status,created_by) values (?,?,?,?,?,?,?,'REQUESTED',?)",
                id, tenant, r.title().trim(), r.description(), r.photoUrl(), r.locationId(), r.locationNote(), actor());
        event(tenant, id, null, "REQUESTED", "Raised");
        audit.record(actor(), "MAINTENANCE_REQUESTED", "MAINTENANCE", id.toString(), "{}");
        return load(id);
    }

    @GetMapping("/requests")
    List<RequestView> list(@RequestParam(required = false) String status) {
        UUID tenant = TenantContext.require();
        String f = status == null || status.isBlank() ? null : status.toUpperCase();
        return db.query(SELECT + "where m.tenant_id=? and (?::text is null or m.status=?) order by m.created_at desc limit 200",
                (rs, n) -> header(rs), tenant, f, f).stream().map(h -> attach(h, events(h.id()))).toList();
    }

    @GetMapping("/requests/{id}")
    RequestView one(@PathVariable UUID id) { return load(id); }

    @PostMapping("/requests/{id}/vendor")
    @Transactional
    RequestView vendor(@PathVariable UUID id, @Valid @RequestBody VendorRequest r) {
        var m = lock(id);
        move(m, "REQUESTED", m.status(), "REQUESTED", "ADMIN");
        db.update("update maintenance.requests set vendor_name=?,updated_at=now() where tenant_id=? and id=?", r.vendorName().trim(), TenantContext.require(), id);
        return load(id);
    }

    @PostMapping("/requests/{id}/quote")
    @Transactional
    RequestView quote(@PathVariable UUID id, @Valid @RequestBody QuoteRequest r) {
        var m = lock(id);
        String from = m.status();
        if (!from.equals("REQUESTED") && !from.equals("QUOTED")) throw new ConflictException("INVALID_TRANSITION: " + from + " -> QUOTED");
        db.update("update maintenance.requests set quote_amount=?,quote_note=?,status='QUOTED',updated_at=now() where tenant_id=? and id=?",
                r.amount(), r.note(), TenantContext.require(), id);
        event(TenantContext.require(), id, from, "QUOTED", "Price proposed");
        audit.record(actor(), "MAINTENANCE_QUOTED", "MAINTENANCE", id.toString(), "{\"amount\":\"" + r.amount().toPlainString() + "\"}");
        return load(id);
    }

    @PostMapping("/requests/{id}/approve")
    @Transactional
    RequestView approve(@PathVariable UUID id) { return transition(id, "APPROVED", "Approved", "ADMIN"); }

    @PostMapping("/requests/{id}/schedule")
    @Transactional
    RequestView schedule(@PathVariable UUID id, @Valid @RequestBody ScheduleRequest r) {
        RequestView v = transition(id, "SCHEDULED", "Visit booked", "ADMIN");
        db.update("update maintenance.requests set scheduled_at=? where tenant_id=? and id=?", r.at(), TenantContext.require(), id);
        return load(id);
    }

    /** The office boy or the administrator says the work was done, with a photo that it was. */
    @PostMapping("/requests/{id}/done")
    @Transactional
    RequestView done(@PathVariable UUID id, @RequestBody(required = false) CompleteRequest r) {
        RequestView v = transition(id, "DONE", "Work done", null);
        db.update("update maintenance.requests set completed_at=now(),completion_photo_url=coalesce(?,completion_photo_url) where tenant_id=? and id=?",
                r == null ? null : r.photoUrl(), TenantContext.require(), id);
        return load(id);
    }

    @PostMapping("/requests/{id}/confirm")
    @Transactional
    RequestView confirm(@PathVariable UUID id) { return transition(id, "CONFIRMED", "Accepted by the company", "ADMIN"); }

    @PostMapping("/requests/{id}/paid")
    @Transactional
    RequestView paid(@PathVariable UUID id) {
        RequestView v = transition(id, "PAID", "Vendor paid", "ADMIN");
        db.update("update maintenance.requests set paid_at=now() where tenant_id=? and id=?", TenantContext.require(), id);
        return load(id);
    }

    @PostMapping("/requests/{id}/reject")
    @Transactional
    RequestView reject(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r) {
        RequestView v = transition(id, "REJECTED", r == null ? null : r.reason(), "ADMIN");
        db.update("update maintenance.requests set reject_reason=? where tenant_id=? and id=?", r == null ? null : r.reason(), TenantContext.require(), id);
        return load(id);
    }

    @PostMapping("/requests/{id}/cancel")
    @Transactional
    RequestView cancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r) {
        return transition(id, "CANCELLED", r == null ? null : r.reason(), "ADMIN");
    }

    // ---- internals

    private RequestView transition(UUID id, String to, String note, String onlyRole) {
        var m = lock(id);
        String from = m.status();
        List<String> allowed = FLOW.getOrDefault(from, Map.of()).getOrDefault(to, List.of());
        String role = onlyRole != null ? onlyRole : currentRole();
        if (!allowed.contains(role)) throw new ConflictException("INVALID_TRANSITION: " + from + " -> " + to);
        db.update("update maintenance.requests set status=?,updated_at=now() where tenant_id=? and id=?", to, TenantContext.require(), id);
        event(TenantContext.require(), id, from, to, note);
        audit.record(actor(), "MAINTENANCE_" + to, "MAINTENANCE", id.toString(), "{\"from\":\"" + from + "\"}");
        return load(id);
    }

    private String currentRole() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return "ADMIN";
        boolean admin = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_COMPANY_ADMIN") || a.getAuthority().equals("ROLE_SUPER_ADMIN"));
        return admin ? "ADMIN" : "PROVIDER";
    }

    private record Locked(UUID id, String status) {}

    private Locked lock(UUID id) {
        return db.query("select id,status from maintenance.requests where tenant_id=? and id=? for update",
                (rs, n) -> new Locked((UUID) rs.getObject(1), rs.getString(2)), TenantContext.require(), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Maintenance request not found"));
    }

    /** A no-op guard used by the vendor step, which only records a name and does not change the state. */
    private void move(Locked m, String expected, String actual, String from, String role) {
        if (!actual.equals(expected)) throw new ConflictException("INVALID_STATE: " + actual);
    }

    private void event(UUID tenant, UUID requestId, String from, String to, String note) {
        db.update("insert into maintenance.events(id,tenant_id,request_id,from_status,to_status,by_user,note) values (?,?,?,?,?,?,?)",
                UUID.randomUUID(), tenant, requestId, from, to, actor(), note);
    }

    private UUID actor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getName() == null) return null;
        try {
            return UUID.fromString(auth.getName());
        } catch (IllegalArgumentException e) {
            return null;      // a service or anonymous principal has no user id; the audit row simply has none
        }
    }

    private List<EventView> events(UUID id) {
        return db.query("select from_status,to_status,at,note from maintenance.events where request_id=? order by at", (rs, n) ->
                new EventView(rs.getString(1), rs.getString(2), rs.getObject(3, OffsetDateTime.class), rs.getString(4)), id);
    }

    private RequestView header(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new RequestView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5, UUID.class), rs.getString(6),
                rs.getString(7), rs.getString(8), rs.getString(9), rs.getBigDecimal(10), rs.getString(11), rs.getObject(12, OffsetDateTime.class),
                rs.getObject(13, OffsetDateTime.class), rs.getString(14), rs.getObject(15, OffsetDateTime.class), rs.getString(16),
                rs.getObject(17, OffsetDateTime.class), List.of());
    }

    private RequestView attach(RequestView v, List<EventView> events) {
        return new RequestView(v.id(), v.title(), v.description(), v.photoUrl(), v.locationId(), v.locationName(), v.locationNote(), v.vendorName(),
                v.status(), v.quoteAmount(), v.quoteNote(), v.scheduledAt(), v.completedAt(), v.completionPhotoUrl(), v.paidAt(), v.rejectReason(), v.createdAt(), events);
    }

    private RequestView load(UUID id) {
        return db.query(SELECT + "where m.tenant_id=? and m.id=?", (rs, n) -> header(rs), TenantContext.require(), id).stream().findFirst()
                .map(h -> attach(h, events(id)))
                .orElseThrow(() -> new NotFoundException("Maintenance request not found"));
    }
}
