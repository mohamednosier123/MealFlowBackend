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
 * Maintenance as the client agreed it: the service coordinator raises the request with a photo and an urgency, an
 * administrator approves the request, the coordinator picks a registered vendor and a visit date, that vendor quotes,
 * the administrator approves the price, the vendor finishes with an after photo, the administrator confirms, finance
 * pays. A vendor may decline; the coordinator then reassigns and the original visit date is kept.
 *
 * <p>An employee sees only the requests he raised. The office boy sees those waiting for a confirmation. The coordinator
 * and the administrators see the queue, and finance sees it because it records the payment. A vendor sees only the
 * requests an offer of his was sent to: the company's queue is not his to read. A driver is not let in at all, on any
 * call: the maintenance queue is not his work, and his employee role must not be a way in.
 */
@RestController
@RequestMapping("/api/v1/maintenance")
@PreAuthorize("!hasRole('DRIVER')")
class MaintenanceController {

    /**
     * Moving a request is not reading it. The coordinator reads the queue and presses nothing in it, so he is refused
     * here even though the class-level rule lets him read. A driver is refused in front of this too, so a driver who
     * also carries the employee role cannot raise a request in the maintenance queue.
     */
    private static final String WRITERS =
            "!hasAnyRole('DRIVER','SERVICE_COORDINATOR') and "
                    + "hasAnyRole('EMPLOYEE','COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN','OFFICE_PROVIDER')";

    record CreateRequest(@NotBlank @Size(max = 160) String title, @Size(max = 800) String description, @Size(max = 500) String photoUrl,
                         UUID locationId, @Size(max = 300) String locationNote, @Size(max = 16) String urgency) {}
    record AssignRequest(@NotNull UUID vendorId, @NotNull OffsetDateTime visitAt) {}
    record QuoteRequest(@NotNull @PositiveOrZero BigDecimal amount, @Size(max = 300) String note) {}
    record CompleteRequest(@Size(max = 500) String photoUrl) {}
    record ReasonRequest(@Size(max = 300) String reason) {}
    record EventView(String from, String to, OffsetDateTime at, String note) {}
    /** One vendor's own price for the job. The company side never fills these in. */
    record OfferView(UUID id, UUID vendorId, String vendorName, BigDecimal amount, String note, String status) {}
    record RequestView(UUID id, String title, String description, String photoUrl, UUID locationId, String locationName, String locationNote,
                       UUID vendorId, String vendorName, String status, String urgency, BigDecimal quoteAmount, String quoteNote,
                       OffsetDateTime scheduledAt, OffsetDateTime completedAt, String completionPhotoUrl, OffsetDateTime paidAt,
                       String rejectReason, OffsetDateTime createdAt, boolean mine, UUID confirmedBy, String confirmedByName,
                       OffsetDateTime confirmedAt, List<EventView> events, List<OfferView> offers) {}

    private static final String SELECT = "select m.id,m.title,m.description,m.photo_url,m.location_id,l.name,m.location_note,m.vendor_id,"
            + "coalesce(v.name_ar, v.name, m.vendor_name),m.status,m.urgency,m.quote_amount,m.quote_note,m.scheduled_at,m.completed_at,"
            + "m.completion_photo_url,m.paid_at,m.reject_reason,m.created_at,m.created_by,"
            + "(select e.full_name from company.employees e where e.user_id=m.confirmed_by and e.tenant_id=m.tenant_id limit 1),"
            + "m.confirmed_by,m.confirmed_at "
            + "from maintenance.requests m left join office.locations l on l.id=m.location_id "
            + "left join vendor.vendors v on v.id=m.vendor_id ";

    private final JdbcTemplate db;
    private final AuditService audit;

    MaintenanceController(JdbcTemplate db, AuditService audit) { this.db = db; this.audit = audit; }

    // ---- who may do what

    private String role() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return "EMPLOYEE";
        List<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority().replace("ROLE_", "")).toList();
        if (roles.contains("COMPANY_ADMIN") || roles.contains("SUPER_ADMIN")) return "ADMIN";
        if (roles.contains("FINANCE_ADMIN")) return "FINANCE";
        if (roles.contains("SERVICE_COORDINATOR")) return "COORDINATOR";
        if (roles.contains("VENDOR_MANAGER")) return "VENDOR";
        if (roles.contains("OFFICE_PROVIDER")) return "PROVIDER";
        return "EMPLOYEE";
    }

    private boolean adminLike() { String r = role(); return r.equals("ADMIN") || r.equals("COORDINATOR") || r.equals("FINANCE"); }

    /** The vendors this signed-in user manages. Empty for everybody who is not a vendor. */
    private List<UUID> myVendors() {
        UUID me = actor();
        if (me == null) return List.of();
        // the token names the user, but the vendor list is keyed by employee: resolve one to the other first
        List<UUID> employees = db.queryForList("select id from company.employees where tenant_id=? and user_id=?",
                UUID.class, TenantContext.require(), me);
        if (employees.isEmpty()) return List.of();
        return db.queryForList("select vendor_id from vendor.vendor_managers where tenant_id=? and employee_id=?",
                UUID.class, TenantContext.require(), employees.get(0));
    }

    // ---- requests

    @PreAuthorize(WRITERS)
    @PostMapping("/requests") @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    @Transactional
    RequestView create(@Valid @RequestBody CreateRequest r) {
        UUID tenant = TenantContext.require();
        if (r.locationId() != null) {
            Integer n = db.queryForObject("select count(*) from office.locations where tenant_id=? and id=?", Integer.class, tenant, r.locationId());
            if (n == null || n == 0) throw new NotFoundException("Location not found");
        }
        String urgency = r.urgency() == null || r.urgency().isBlank() ? "NORMAL" : r.urgency().toUpperCase();
        if (!List.of("LOW", "NORMAL", "URGENT").contains(urgency)) urgency = "NORMAL";
        UUID id = UUID.randomUUID();
        db.update("insert into maintenance.requests(id,tenant_id,title,description,photo_url,location_id,location_note,status,urgency,created_by) "
                        + "values (?,?,?,?,?,?,?,'REQUESTED',?,?)",
                id, tenant, r.title().trim(), r.description(), r.photoUrl(), r.locationId(), r.locationNote(), urgency, actor());
        event(tenant, id, null, "REQUESTED", "Raised");
        audit.record(actor(), "MAINTENANCE_REQUESTED", "MAINTENANCE", id.toString(), "{}");
        return load(id);
    }

    @GetMapping("/requests")
    List<RequestView> list(@RequestParam(required = false) String status) {
        UUID tenant = TenantContext.require();
        String f = status == null || status.isBlank() ? null : status.toUpperCase();
        UUID me = actor();
        if (role().equals("VENDOR")) {
            List<UUID> vendors = myVendors();
            if (vendors.isEmpty()) return List.of();
            return db.query(SELECT + "where m.tenant_id=? and exists (select 1 from maintenance.offers o where o.request_id=m.id "
                                    + "and o.vendor_id = any(?)) and (?::text is null or m.status=?) order by m.created_at desc limit 200",
                            (rs, n) -> header(rs, me), tenant, vendors.toArray(new UUID[0]), f, f)
                    .stream().map(h -> attach(h, events(h.id()))).toList();
        }
        if (adminLike()) {
            return db.query(SELECT + "where m.tenant_id=? and (?::text is null or m.status=?) order by m.created_at desc limit 200",
                            (rs, n) -> header(rs, me), tenant, f, f)
                    .stream().map(h -> attach(h, events(h.id()))).toList();
        }
        // an employee sees the requests he raised, and the office boy sees those waiting for a confirmation
        return db.query(SELECT + "where m.tenant_id=? and (m.created_by=? or (m.status in ('DONE') and ? = 'PROVIDER')) "
                                + "and (?::text is null or m.status=?) order by m.created_at desc limit 200",
                        (rs, n) -> header(rs, me), tenant, me, role(), f, f)
                .stream().map(h -> attach(h, events(h.id()))).toList();
    }

    @GetMapping("/requests/{id}")
    RequestView one(@PathVariable UUID id) {
        RequestView v = load(id);
        if (adminLike() || v.mine()) return v;
        if (role().equals("VENDOR") && v.vendorId() != null && myVendors().contains(v.vendorId())) return v;
        if (role().equals("PROVIDER") && v.status().equals("DONE")) return v;
        throw new NotFoundException("Maintenance request not found");
    }

    /** 1. The administrator accepts the request. */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/approve")
    @Transactional
    RequestView approve(@PathVariable UUID id) {
        RequestView v = transition(id, "REQUESTED", "APPROVED", "Approved", "ADMIN");
        db.update("update maintenance.requests set approved_at=now() where tenant_id=? and id=?", TenantContext.require(), id);
        return load(v.id());
    }

    /**
     * 2. The coordinator invites a registered vendor and sets the visit date. He may invite several: each of them sends
     * his own price and the coordinator then picks one. Allowed again after a vendor declined.
     */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/assign")
    @Transactional
    RequestView assign(@PathVariable UUID id, @Valid @RequestBody AssignRequest r) {
        UUID tenant = TenantContext.require();
        Integer exists = db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and id=?", Integer.class, tenant, r.vendorId());
        if (exists == null || exists == 0) throw new NotFoundException("Vendor not found");
        var m = lock(id);
        String from = m.status();
        if (!List.of("APPROVED", "DECLINED", "ASSIGNED", "QUOTED").contains(from))
            throw new ConflictException("INVALID_TRANSITION: " + from + " -> ASSIGNED");
        if (!adminLike()) throw new ConflictException("NOT_ALLOWED: only the service coordinator invites a vendor");
        db.update("insert into maintenance.offers(id,tenant_id,request_id,vendor_id,status) values (?,?,?,?,'INVITED') "
                        + "on conflict (request_id, vendor_id) do update set status=case when maintenance.offers.status='OFFERED' "
                        + "then 'OFFERED' else 'INVITED' end, updated_at=now()",
                UUID.randomUUID(), tenant, id, r.vendorId());
        db.update("update maintenance.requests set vendor_id=?,vendor_name=null,status='ASSIGNED',scheduled_at=?,assigned_at=now(),declined_at=null,"
                        + "updated_at=now() where tenant_id=? and id=?",
                r.vendorId(), r.visitAt(), tenant, id);
        event(tenant, id, from, "ASSIGNED", from.equals("DECLINED") ? "Reassigned to another vendor, same visit date" : "Vendor invited, visit date set");
        audit.record(actor(), "MAINTENANCE_ASSIGNED", "MAINTENANCE", id.toString(), "{}");
        return load(id);
    }

    /** 3. The vendor says no. The visit date stays so the coordinator can hand it to somebody else. */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/decline")
    @Transactional
    RequestView decline(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r) {
        var m = lock(id);
        if (!List.of("ASSIGNED", "QUOTED").contains(m.status())) throw new ConflictException("INVALID_TRANSITION: " + m.status() + " -> DECLINED");
        assertMyOffer(id);
        db.update("update maintenance.offers set status='NOT_CHOSEN',updated_at=now() where tenant_id=? and request_id=? and vendor_id = any(?)",
                TenantContext.require(), id, myVendors().toArray(new UUID[0]));
        db.update("update maintenance.requests set status='DECLINED',declined_at=now(),reject_reason=?,updated_at=now() where tenant_id=? and id=?",
                r == null ? null : r.reason(), TenantContext.require(), id);
        event(TenantContext.require(), id, "ASSIGNED", "DECLINED", r == null ? "Vendor declined" : r.reason());
        return load(id);
    }

    /** 4. The vendor sends his own price. Nobody on the company side types it for him. */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/quote")
    @Transactional
    RequestView quote(@PathVariable UUID id, @Valid @RequestBody QuoteRequest r) {
        UUID tenant = TenantContext.require();
        var m = lock(id);
        if (!List.of("ASSIGNED", "QUOTED").contains(m.status())) throw new ConflictException("INVALID_TRANSITION: " + m.status() + " -> QUOTED");
        assertMyOffer(id);
        int mine = db.update("update maintenance.offers set amount=?,note=?,status='OFFERED',updated_at=now() "
                        + "where tenant_id=? and request_id=? and vendor_id = any(?)",
                r.amount(), r.note(), tenant, id, myVendors().toArray(new UUID[0]));
        if (mine == 0) throw new ConflictException("NOT_ALLOWED: this vendor was not invited to this request");
        db.update("update maintenance.requests set quote_amount=?,quote_note=?,status='QUOTED',updated_at=now() where tenant_id=? and id=?",
                r.amount(), r.note(), tenant, id);
        event(tenant, id, m.status(), "QUOTED", "Vendor sent a price");
        audit.record(actor(), "MAINTENANCE_QUOTED", "MAINTENANCE", id.toString(), "{\"amount\":\"" + r.amount().toPlainString() + "\"}");
        return load(id);
    }

    /** 4b. The coordinator compares the offers and picks one. The price is the vendor's, not his. */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/offers/{offerId}/select")
    @Transactional
    RequestView selectOffer(@PathVariable UUID id, @PathVariable UUID offerId) {
        UUID tenant = TenantContext.require();
        var m = lock(id);
        if (!List.of("QUOTED", "ASSIGNED").contains(m.status())) throw new ConflictException("INVALID_TRANSITION: " + m.status() + " -> SELECTED");
        if (!adminLike()) throw new ConflictException("NOT_ALLOWED: only the service coordinator chooses the offer");
        var chosen = db.query("select vendor_id,amount,note from maintenance.offers where tenant_id=? and request_id=? and id=? and status='OFFERED'",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getBigDecimal(2), rs.getString(3)}, tenant, id, offerId)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Offer not found or it has no price yet"));
        UUID vendor = (UUID) chosen[0];
        java.math.BigDecimal amount = (java.math.BigDecimal) chosen[1];
        db.update("update maintenance.offers set status=case when id=? then 'SELECTED' else 'NOT_CHOSEN' end, updated_at=now() "
                + "where tenant_id=? and request_id=?", offerId, tenant, id);
        db.update("update maintenance.requests set vendor_id=?,vendor_name=null,quote_amount=?,quote_note=?,status='SELECTED',updated_at=now() "
                + "where tenant_id=? and id=?", vendor, amount, chosen[2], tenant, id);
        event(tenant, id, m.status(), "SELECTED", "Offer chosen");
        audit.record(actor(), "MAINTENANCE_OFFER_SELECTED", "MAINTENANCE", id.toString(), "{\"offer\":\"" + offerId + "\"}");
        return load(id);
    }

    /** 5. The administrator accepts the price. */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/approve-price")
    @Transactional
    RequestView approvePrice(@PathVariable UUID id) {
        RequestView v = transition(id, "SELECTED", "PRICE_APPROVED", "Price approved", "ADMIN");
        db.update("update maintenance.requests set price_approved_at=now() where tenant_id=? and id=?", TenantContext.require(), id);
        return load(v.id());
    }

    /** 6. The vendor finishes the work and uploads the after photo. */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/complete")
    @Transactional
    RequestView complete(@PathVariable UUID id, @RequestBody(required = false) CompleteRequest r) {
        var m = lock(id);
        if (!m.status().equals("PRICE_APPROVED")) throw new ConflictException("INVALID_TRANSITION: " + m.status() + " -> DONE");
        assertMyOffer(id);
        db.update("update maintenance.requests set status='DONE',completed_at=now(),completion_photo_url=coalesce(?,completion_photo_url),updated_at=now() "
                + "where tenant_id=? and id=?", r == null ? null : r.photoUrl(), TenantContext.require(), id);
        event(TenantContext.require(), id, "PRICE_APPROVED", "DONE", "Work finished");
        return load(id);
    }

    /**
     * 7. The work is confirmed once, by the administrator or by the person who asked for it.
     * Whoever confirms, the other side sees his name and the time, and nobody confirms twice.
     */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/confirm")
    @Transactional
    RequestView confirm(@PathVariable UUID id) {
        UUID tenant = TenantContext.require();
        UUID me = actor();
        record Locked(UUID id, String status, UUID createdBy) {}
        var m = db.query("select id,status,created_by from maintenance.requests where tenant_id=? and id=? for update",
                (rs, n) -> new Locked(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class)), tenant, id)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Maintenance request not found"));
        if ("CONFIRMED".equals(m.status())) throw new ConflictException("ALREADY_CONFIRMED: the work was already confirmed");
        if (!"DONE".equals(m.status())) throw new ConflictException("INVALID_TRANSITION: " + m.status() + " -> CONFIRMED");
        boolean admin = role().equals("ADMIN");
        boolean requester = m.createdBy() != null && m.createdBy().equals(me);
        if (!admin && !requester) throw new ConflictException("NOT_ALLOWED: only the administrator or the person who asked for this work can confirm it");
        String who = fullName(tenant, me);
        db.update("update maintenance.requests set status='CONFIRMED',confirmed_by=?,confirmed_at=now(),updated_at=now() where tenant_id=? and id=?",
                me, tenant, id);
        event(tenant, id, "DONE", "CONFIRMED", (admin ? "Confirmed by the administrator" : "Confirmed by the person who asked")
                + (who == null ? "" : " - " + who));
        audit.record(me, "MAINTENANCE_CONFIRMED", "MAINTENANCE", id.toString(), "{\"by\":\"" + (admin ? "ADMIN" : "REQUESTER") + "\"}");
        return load(id);
    }

    private String fullName(UUID tenant, UUID userId) {
        if (userId == null) return null;
        return db.query("select full_name from company.employees where tenant_id=? and user_id=?",
                (rs, n) -> rs.getString(1), tenant, userId).stream().findFirst().orElse(null);
    }

    /** 8. Finance records the payment. */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/paid")
    @Transactional
    RequestView paid(@PathVariable UUID id) {
        RequestView v = transition(id, "CONFIRMED", "PAID", "Vendor paid", "FINANCE");
        db.update("update maintenance.requests set paid_at=now() where tenant_id=? and id=?", TenantContext.require(), id);
        return load(v.id());
    }

    /** The states a request can still be refused from: everything up to the agreed price. */
    private static final java.util.Set<String> REJECTABLE =
            java.util.Set.of("REQUESTED", "APPROVED", "DECLINED", "ASSIGNED", "QUOTED", "SELECTED");

    /**
     * Refusing the work. The person who asked for it can refuse it as well as the administrator, but only before the
     * price is approved: once it is, the technician has a job and the way out is a cancellation, not a rejection.
     */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/reject")
    @Transactional
    RequestView reject(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r) {
        UUID tenant = TenantContext.require();
        UUID me = actor();
        record Locked(UUID id, String status, UUID createdBy) {}
        var m = db.query("select id,status,created_by from maintenance.requests where tenant_id=? and id=? for update",
                (rs, n) -> new Locked(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class)), tenant, id)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Maintenance request not found"));
        if (!REJECTABLE.contains(m.status()))
            throw new ConflictException("INVALID_TRANSITION: " + m.status() + " -> REJECTED; a request is rejected only from "
                    + String.join(", ", REJECTABLE.stream().sorted().toList()));
        boolean admin = role().equals("ADMIN");
        boolean requester = m.createdBy() != null && m.createdBy().equals(me);
        if (!admin && !requester)
            throw new ConflictException("NOT_ALLOWED: only the person who asked for this work or an administrator can reject it");
        String reason = r == null ? null : r.reason();
        db.update("update maintenance.requests set status='REJECTED',reject_reason=?,updated_at=now() where tenant_id=? and id=?", reason, tenant, id);
        event(tenant, id, m.status(), "REJECTED", reason);
        audit.record(me, "MAINTENANCE_REJECTED", "MAINTENANCE", id.toString(), "{\"from\":\"" + m.status() + "\",\"by\":\"" + (admin ? "ADMIN" : "REQUESTER") + "\"}");
        return load(id);
    }

    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/cancel")
    @Transactional
    RequestView cancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r) {
        return transition(id, null, "CANCELLED", r == null ? null : r.reason(), "ADMIN");
    }

    // ---- internals

    /** A vendor may only act on a request he was invited to. */
    private void assertMyOffer(UUID id) {
        List<UUID> mine = myVendors();
        if (mine.isEmpty()) throw new ConflictException("NOT_ALLOWED: this request belongs to another vendor");
        Integer n = db.queryForObject("select count(*) from maintenance.offers where tenant_id=? and request_id=? and vendor_id = any(?)",
                Integer.class, TenantContext.require(), id, mine.toArray(new UUID[0]));
        if (n == null || n == 0) throw new ConflictException("NOT_ALLOWED: this request belongs to another vendor");
    }

    private List<OfferView> offers(UUID requestId) {
        return db.query("select o.id,o.vendor_id,coalesce(v.name_ar, v.name, v.name_en),o.amount,o.note,o.status "
                        + "from maintenance.offers o left join vendor.vendors v on v.id=o.vendor_id "
                        + "where o.tenant_id=? and o.request_id=? order by o.created_at",
                (rs, n) -> new OfferView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getBigDecimal(4),
                        rs.getString(5), rs.getString(6)), TenantContext.require(), requestId);
    }

    private RequestView transition(UUID id, String expectedFrom, String to, String note, String onlyRole) {
        var m = lock(id);
        String from = m.status();
        if (expectedFrom != null && !expectedFrom.equals(from)) throw new ConflictException("INVALID_TRANSITION: " + from + " -> " + to);
        String r = role();
        boolean allowed = onlyRole == null
                || onlyRole.equals("ADMIN") && r.equals("ADMIN")
                || onlyRole.equals("FINANCE") && (r.equals("FINANCE") || r.equals("ADMIN"));
        if (!allowed) throw new ConflictException("NOT_ALLOWED: " + r + " cannot move " + from + " -> " + to);
        db.update("update maintenance.requests set status=?,updated_at=now() where tenant_id=? and id=?", to, TenantContext.require(), id);
        event(TenantContext.require(), id, from, to, note);
        audit.record(actor(), "MAINTENANCE_" + to, "MAINTENANCE", id.toString(), "{\"from\":\"" + from + "\"}");
        return load(id);
    }

    private record Locked(UUID id, String status) {}

    private Locked lock(UUID id) {
        return db.query("select id,status from maintenance.requests where tenant_id=? and id=? for update",
                (rs, n) -> new Locked((UUID) rs.getObject(1), rs.getString(2)), TenantContext.require(), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Maintenance request not found"));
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
            return null;
        }
    }

    private List<EventView> events(UUID id) {
        return db.query("select from_status,to_status,at,note from maintenance.events where request_id=? order by at", (rs, n) ->
                new EventView(rs.getString(1), rs.getString(2), rs.getObject(3, OffsetDateTime.class), rs.getString(4)), id);
    }

    private RequestView header(java.sql.ResultSet rs, UUID me) throws java.sql.SQLException {
        UUID createdBy = rs.getObject(20, UUID.class);
        return new RequestView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5, UUID.class),
                rs.getString(6), rs.getString(7), rs.getObject(8, UUID.class), rs.getString(9), rs.getString(10), rs.getString(11),
                rs.getBigDecimal(12), rs.getString(13), rs.getObject(14, OffsetDateTime.class), rs.getObject(15, OffsetDateTime.class),
                rs.getString(16), rs.getObject(17, OffsetDateTime.class), rs.getString(18), rs.getObject(19, OffsetDateTime.class),
                me != null && me.equals(createdBy), rs.getObject(22, UUID.class), rs.getString(21), rs.getObject(23, OffsetDateTime.class),
                List.of(), List.of());
    }

    private RequestView attach(RequestView v, List<EventView> events) {
        return new RequestView(v.id(), v.title(), v.description(), v.photoUrl(), v.locationId(), v.locationName(), v.locationNote(),
                v.vendorId(), v.vendorName(), v.status(), v.urgency(), v.quoteAmount(), v.quoteNote(), v.scheduledAt(), v.completedAt(),
                v.completionPhotoUrl(), v.paidAt(), v.rejectReason(), v.createdAt(), v.mine(), v.confirmedBy(), v.confirmedByName(),
                v.confirmedAt(), events, offers(v.id()));
    }

    private RequestView load(UUID id) {
        UUID me = actor();
        return db.query(SELECT + "where m.tenant_id=? and m.id=?", (rs, n) -> header(rs, me), TenantContext.require(), id).stream().findFirst()
                .map(h -> attach(h, events(id)))
                .orElseThrow(() -> new NotFoundException("Maintenance request not found"));
    }
}
