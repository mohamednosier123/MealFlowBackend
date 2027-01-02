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
                    + "hasAnyRole('EMPLOYEE','COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN','OFFICE_PROVIDER','VENDOR_MANAGER')";

    /**
     * The steps that are the coordinator's own: he invites the workshop, compares the offers and approves the price he
     * chose. Reading the queue was never the whole of his job, and the screen already told him to pick an offer while the
     * server answered 403.
     */
    private static final String COORDINATOR_STEPS =
            "!hasRole('DRIVER') and hasAnyRole('SERVICE_COORDINATOR','COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')";

    /**
     * A fault, with the workshop it goes to when the person raising it already knows. {@code vendorId} and
     * {@code visitAt} are optional; without them the request waits in REQUESTED for an administrator to send it on.
     */
    record MaintenanceCreateRequest(@NotBlank @Size(max = 160) String title, @Size(max = 800) String description, @Size(max = 500) String photoUrl,
                         UUID locationId, @Size(max = 300) String locationNote, @Size(max = 16) String urgency,
                         UUID vendorId, OffsetDateTime visitAt) {}
    record MaintenanceAssignRequest(@NotNull UUID vendorId, @NotNull OffsetDateTime visitAt) {}
    /** A second offer is a new price after the visit, and it has to say why the first one no longer stands. */
    record MaintenanceQuoteRequest(@NotNull @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal amount, @Size(max = 300) String note,
                                   @Size(max = 300) String reason,
                                   /** The visit's own price, declared with the first offer. Null means the visit is free. */
                                   @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal inspectionFee) {}
    record MaintenanceCompleteRequest(@Size(max = 500) String photoUrl) {}
    record MaintenanceReasonRequest(@Size(max = 300) String reason) {}
    record MaintenanceEventView(String from, String to, OffsetDateTime at, String note) {}
    /** One vendor's own price for the job. The company side never fills these in. */
    record MaintenanceOfferView(UUID id, UUID vendorId, String vendorName, BigDecimal amount, String note, String status) {}
    record MaintenanceRequestView(UUID id, String title, String description, String photoUrl, UUID locationId, String locationName, String locationNote,
                       UUID vendorId, String vendorName, String status, String urgency, BigDecimal quoteAmount, String quoteNote,
                       OffsetDateTime scheduledAt, OffsetDateTime completedAt, String completionPhotoUrl, OffsetDateTime paidAt,
                       String rejectReason, OffsetDateTime createdAt, boolean mine, UUID confirmedBy, String confirmedByName,
                       OffsetDateTime confirmedAt, List<MaintenanceEventView> events, List<MaintenanceOfferView> offers,
                       BigDecimal inspectionFee) {}

    private static final String SELECT = "select m.id,m.title,m.description,m.photo_url,m.location_id,l.name,m.location_note,m.vendor_id,"
            + "coalesce(v.name_ar, v.name, m.vendor_name),m.status,m.urgency,m.quote_amount,m.quote_note,m.scheduled_at,m.completed_at,"
            + "m.completion_photo_url,m.paid_at,m.reject_reason,m.created_at,m.created_by,m.inspection_fee,"
            + "(select e.full_name from company.employees e where e.user_id=m.confirmed_by and e.tenant_id=m.tenant_id limit 1),"
            + "m.confirmed_by,m.confirmed_at "
            + "from maintenance.requests m left join office.locations l on l.id=m.location_id "
            + "left join vendor.vendors v on v.id=m.vendor_id ";

    private final JdbcTemplate db;
    private final AuditService audit;
    private final org.springframework.context.ApplicationEventPublisher events;

    MaintenanceController(JdbcTemplate db, AuditService audit, org.springframework.context.ApplicationEventPublisher events) {
        this.db = db; this.audit = audit; this.events = events;
    }

    // ---- telling the person whose turn it is

    /**
     * A maintenance request moved and somebody has to know. The rule every step here follows: the notice goes to
     * whoever has to act next, never to the person who just acted - the dispatcher drops the actor from the recipients
     * by itself, so the call sites only name the role that owns the next step.
     */
    private void notifyStep(UUID tenant, java.util.Collection<UUID> people, String titleEn, String titleAr,
                            String bodyEn, String bodyAr, UUID requestId) {
        if (people == null || people.isEmpty()) return;
        java.util.Map<String, String> params = new java.util.HashMap<>();
        params.put("t_en", titleEn); params.put("t_ar", titleAr);
        params.put("b_en", bodyEn); params.put("b_ar", bodyAr);
        events.publishEvent(new com.app.office.OfficeNotification(tenant, people, params, "MAINTENANCE_REQUEST",
                String.valueOf(requestId), "MAINTENANCE_UPDATE", actor()));
    }

    /**
     * Each step has one owner, and the notice goes to that owner alone. A notice that also lands on the person who
     * cannot press the button is a notice that teaches people to ignore the bell.
     */
    private List<UUID> peopleWithRole(UUID tenant, String... roles) {
        return db.query("select e.id from company.employees e join identity.user_roles ur on ur.user_id=e.user_id "
                        + "where e.tenant_id=? and e.active and ur.role = any(?)",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, roles);
    }

    /** Choosing between offers is the coordinator's own step. */
    private List<UUID> coordinators(UUID tenant) { return peopleWithRole(tenant, "SERVICE_COORDINATOR"); }

    /** Approving the price, and being told when there is nothing left to press, is the administrator's. */
    private List<UUID> administrators(UUID tenant) { return peopleWithRole(tenant, "COMPANY_ADMIN", "SUPER_ADMIN"); }

    /** Recording the payment is the money desk's. */
    private List<UUID> financeDesk(UUID tenant) { return peopleWithRole(tenant, "FINANCE_ADMIN"); }

    private List<UUID> vendorPeople(UUID tenant, UUID vendorId) {
        if (vendorId == null) return List.of();
        return db.query("select employee_id from vendor.vendor_managers where tenant_id=? and vendor_id=?",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, vendorId);
    }

    private List<UUID> employeeOfUser(UUID tenant, UUID userId) {
        if (userId == null) return List.of();
        return db.query("select id from company.employees where tenant_id=? and user_id=?",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, userId);
    }

    /** The person who reported the fault: the work is his to confirm. */
    private List<UUID> requester(UUID tenant, UUID requestId) {
        return db.query("select created_by from maintenance.requests where tenant_id=? and id=?",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, requestId).stream().findFirst()
                .map(user -> employeeOfUser(tenant, user)).orElse(List.of());
    }

    private String titleOf(UUID tenant, UUID requestId) {
        return db.query("select title from maintenance.requests where tenant_id=? and id=?",
                (rs, n) -> rs.getString(1), tenant, requestId).stream().findFirst().orElse("");
    }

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
    MaintenanceRequestView create(@Valid @RequestBody MaintenanceCreateRequest r) {
        UUID tenant = TenantContext.require();
        if (r.locationId() != null) {
            Integer n = db.queryForObject("select count(*) from office.locations where tenant_id=? and id=?", Integer.class, tenant, r.locationId());
            if (n == null || n == 0) throw new NotFoundException("Location not found");
        }
        if (r.visitAt() != null && !r.visitAt().isAfter(java.time.OffsetDateTime.now()))
            throw new com.app.shared.DomainException("VISIT_IN_PAST: the visit time " + r.visitAt()
                    + " has already passed; pick a coming day");
        String urgency = r.urgency() == null || r.urgency().isBlank() ? "NORMAL" : r.urgency().toUpperCase();
        if (!List.of("LOW", "NORMAL", "URGENT").contains(urgency)) urgency = "NORMAL";
        // A workshop named here is invited in the same breath. Before this the field was ignored, so a request arrived
        // with no vendor and nothing could move it: assign wanted APPROVED, and the person who raised it could not even
        // call it off.
        if (r.vendorId() != null) {
            Integer exists = db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and id=?", Integer.class, tenant, r.vendorId());
            if (exists == null || exists == 0) throw new NotFoundException("VENDOR_NOT_FOUND");
        }
        UUID id = UUID.randomUUID();
        boolean invited = r.vendorId() != null;
        db.update("insert into maintenance.requests(id,tenant_id,title,description,photo_url,location_id,location_note,status,urgency,created_by,"
                        + "vendor_id,scheduled_at,assigned_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, tenant, r.title().trim(), r.description(), r.photoUrl(), r.locationId(), r.locationNote(),
                invited ? "ASSIGNED" : "REQUESTED", urgency, actor(),
                r.vendorId(), invited ? r.visitAt() : null, invited ? java.time.OffsetDateTime.now() : null);
        event(tenant, id, null, invited ? "ASSIGNED" : "REQUESTED", invited ? "Raised and sent to a workshop" : "Raised");
        audit.record(actor(), "MAINTENANCE_REQUESTED", "MAINTENANCE", id.toString(),
                invited ? "{\"vendor\":\"" + r.vendorId() + "\"}" : "{}");
        if (invited) {
            db.update("insert into maintenance.offers(id,tenant_id,request_id,vendor_id,status) values (?,?,?,?,'INVITED') "
                    + "on conflict (request_id, vendor_id) where status in ('INVITED','OFFERED','SELECTED') "
                    + "do update set status='INVITED', updated_at=now()",
                    UUID.randomUUID(), tenant, id, r.vendorId());
            audit.record(actor(), "MAINTENANCE_ASSIGNED", "MAINTENANCE", id.toString(), "{\"vendor\":\"" + r.vendorId() + "\"}");
        }
        // Whoever has to move it next: the workshop when one was named, otherwise the coordinator and the administrators.
        notifyStep(tenant, invited ? vendorPeople(tenant, r.vendorId()) : coordinators(tenant),
                "A fault needs a price", "عطل محتاج تسعير",
                r.title().trim(), r.title().trim(), id);
        return load(id);
    }

    @GetMapping("/requests")
    List<MaintenanceRequestView> list(@RequestParam(required = false) String status) {
        UUID tenant = TenantContext.require();
        String f = status == null || status.isBlank() ? null : status.toUpperCase();
        UUID me = actor();
        if (role().equals("VENDOR")) {
            List<UUID> vendors = myVendors();
            if (vendors.isEmpty()) return List.of();
            // The request he is on, not every request he was ever invited to: a request handed to another supplier is
            // not his queue any more.
            return db.query(SELECT + "where m.tenant_id=? and m.vendor_id = any(?) and (?::text is null or m.status=?) order by m.created_at desc limit 200",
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
    MaintenanceRequestView one(@PathVariable UUID id) {
        MaintenanceRequestView v = load(id);
        if (adminLike() || v.mine()) return v;
        if (role().equals("VENDOR") && v.vendorId() != null && myVendors().contains(v.vendorId())) return v;   // assigned to him
        if (role().equals("PROVIDER") && v.status().equals("DONE")) return v;
        throw new NotFoundException("Maintenance request not found");
    }

    /**
     * 2. The coordinator invites a registered vendor and sets the visit date. He may invite several: each of them sends
     * his own price and the coordinator then picks one. Allowed again after a vendor declined.
     */
    @PreAuthorize(COORDINATOR_STEPS)
    @PostMapping("/requests/{id}/assign")
    @Transactional
    MaintenanceRequestView assign(@PathVariable UUID id, @Valid @RequestBody MaintenanceAssignRequest r) {
        UUID tenant = TenantContext.require();
        Integer exists = db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and id=?", Integer.class, tenant, r.vendorId());
        if (exists == null || exists == 0) throw new NotFoundException("Vendor not found");
        var m = lock(id);
        String from = m.status();
        // REQUESTED is in the list because handing a fault to a workshop is the first thing an administrator does with
        // it: requiring a separate approve first left every request sitting in REQUESTED with nothing able to move it.
        if (!List.of("REQUESTED", "APPROVED", "DECLINED", "ASSIGNED", "QUOTED").contains(from))
            throw new ConflictException("INVALID_TRANSITION: " + from + " -> ASSIGNED");
        if (!adminLike()) throw new ConflictException("NOT_ALLOWED: only the service coordinator invites a vendor");
        if (r.visitAt() == null || !r.visitAt().isAfter(java.time.OffsetDateTime.now()))
            throw new com.app.shared.DomainException("VISIT_IN_PAST: the visit time "
                    + (r.visitAt() == null ? "is missing" : r.visitAt() + " has already passed") + "; pick a coming day");
        db.update("insert into maintenance.offers(id,tenant_id,request_id,vendor_id,status) values (?,?,?,?,'INVITED') "
                        + "on conflict (request_id, vendor_id) where status in ('INVITED','OFFERED','SELECTED') "
                        + "do update set status=case when maintenance.offers.status='OFFERED' "
                        + "then 'OFFERED' else 'INVITED' end, updated_at=now()",
                UUID.randomUUID(), tenant, id, r.vendorId());
        db.update("update maintenance.requests set vendor_id=?,vendor_name=null,status='ASSIGNED',scheduled_at=?,assigned_at=now(),declined_at=null,"
                        + "updated_at=now() where tenant_id=? and id=?",
                r.vendorId(), r.visitAt(), tenant, id);
        event(tenant, id, from, "ASSIGNED", from.equals("DECLINED") ? "Reassigned to another vendor, same visit date" : "Vendor invited, visit date set");
        audit.record(actor(), "MAINTENANCE_ASSIGNED", "MAINTENANCE", id.toString(), "{}");
        notifyStep(tenant, vendorPeople(tenant, r.vendorId()), "A fault needs a price", "عطل محتاج تسعير",
                titleOf(tenant, id), titleOf(tenant, id), id);
        return load(id);
    }

    /** 3. The vendor says no. The visit date stays so the coordinator can hand it to somebody else. */
    // Not only the writers: a coordinator or an administrator who presses it is told that the refusal belongs to the
    // vendor who owns the request, instead of a bare 403 that reads like a bug in the app.
    @PreAuthorize("!hasRole('DRIVER')")
    @PostMapping("/requests/{id}/decline")
    @Transactional
    MaintenanceRequestView decline(@PathVariable UUID id, @RequestBody(required = false) MaintenanceReasonRequest r) {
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
    MaintenanceRequestView quote(@PathVariable UUID id, @Valid @RequestBody MaintenanceQuoteRequest r) {
        UUID tenant = TenantContext.require();
        var m = lock(id);
        // The first price comes from an assigned request. Every later price is a revision: the technician found more than
        // he priced, and he sends it after the offer was chosen or the price was approved - which is when he is standing
        // in front of the fault. Refusing those states left the revision path untestable and the job stuck.
        if (!List.of("ASSIGNED", "QUOTED", "SELECTED", "PRICE_APPROVED", "DONE").contains(m.status()))
            throw new ConflictException("INVALID_TRANSITION: " + m.status() + " -> QUOTED");
        // The technician who finds more than he priced does not start the work: he sends a new price with the reason, and
        // the person who asked decides. The reason is what the employee reads before he pays more than he agreed to.
        boolean revised = !List.of("ASSIGNED", "QUOTED").contains(m.status());
        if (revised && (r.reason() == null || r.reason().isBlank()))
            throw new ConflictException("QUOTE_REASON_REQUIRED: a new price after the visit has to say why the first one changed");
        assertMyOffer(id);
        UUID myVendor = db.queryForObject("select vendor_id from maintenance.requests where tenant_id=? and id=?", UUID.class, tenant, id);
        // A done job that turns out to have cost more is a corrected price, not a new decision: the work is already
        // done, so the request stays DONE and only the number it is paid at changes.
        boolean staysDone = "DONE".equals(m.status());
        if (revised) {
            // A revision is a new offer, never an edit of the old one: the reviewer has to see that the price went from
            // 400 to 650, and an overwritten row showed only the final number with no history behind it.
            db.update("update maintenance.offers set status='SUPERSEDED',updated_at=now() "
                            + "where tenant_id=? and request_id=? and vendor_id=? and status in ('OFFERED','SELECTED','INVITED')",
                    tenant, id, myVendor);
            db.update("insert into maintenance.offers(id,tenant_id,request_id,vendor_id,amount,note,status) values (?,?,?,?,?,?,?)",
                    UUID.randomUUID(), tenant, id, myVendor, r.amount(), r.note(), staysDone ? "OFFERED" : "SELECTED");
        } else {
            int mine = db.update("update maintenance.offers set amount=?,note=?,status='OFFERED',updated_at=now() "
                            + "where tenant_id=? and request_id=? and vendor_id = any(?)",
                    r.amount(), r.note(), tenant, id, myVendors().toArray(new UUID[0]));
            if (mine == 0) throw new ConflictException("NOT_ALLOWED: this vendor was not invited to this request");
        }
        // A revised price comes from the workshop already assigned, so it is selected on arrival and waits for the
        // requester's decision instead of another round of choosing - unless the work is already done.
        String after = revised ? (staysDone ? "DONE" : "SELECTED") : "QUOTED";
        db.update("update maintenance.requests set quote_amount=?,quote_note=?,status=?,inspection_fee=coalesce(?,inspection_fee),updated_at=now() where tenant_id=? and id=?",
                r.amount(), r.note(), after, r.inspectionFee(), tenant, id);
        event(tenant, id, m.status(), after, revised ? r.reason().trim() : "Vendor sent a price");
        audit.record(actor(), "MAINTENANCE_QUOTED", "MAINTENANCE", id.toString(), "{\"amount\":\"" + r.amount().toPlainString() + "\""
                + (revised ? ",\"revised\":true,\"reason\":\"" + r.reason().trim().replace("\"", "'") + "\"" : "") + "}");
        if (revised && !staysDone) {
            UUID requester = db.query("select e.id from company.employees e join maintenance.requests m on m.created_by=e.user_id and m.tenant_id=e.tenant_id "
                            + "where m.tenant_id=? and m.id=?", (rs, n) -> rs.getObject(1, UUID.class), tenant, id).stream().findFirst().orElse(null);
            if (requester != null) notifyStep(tenant, List.of(requester), "A new price is waiting for your answer", "عرض سعر جديد مستني موافقتك",
                    titleOf(tenant, id) + " · " + r.amount().toPlainString() + " EGP", titleOf(tenant, id) + " · " + r.amount().toPlainString() + " جنيه", id);
        } else {
            notifyStep(tenant, coordinators(tenant), "A price is waiting to be chosen", "عرض سعر مستني اختيار",
                    titleOf(tenant, id) + " · " + r.amount().toPlainString() + " EGP",
                    titleOf(tenant, id) + " · " + r.amount().toPlainString() + " جنيه", id);
        }
        return load(id);
    }

    /** 4b. The coordinator compares the offers and picks one. The price is the vendor's, not his. */
    @PreAuthorize(COORDINATOR_STEPS)
    @PostMapping("/requests/{id}/offers/{offerId}/select")
    @Transactional
    MaintenanceRequestView selectOffer(@PathVariable UUID id, @PathVariable UUID offerId) {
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
        notifyStep(tenant, administrators(tenant), "A price is waiting for approval", "سعر مستني اعتماد",
                titleOf(tenant, id) + " · " + amount.toPlainString() + " EGP",
                titleOf(tenant, id) + " · " + amount.toPlainString() + " جنيه", id);
        return load(id);
    }

    /**
     * 5. The person who asked for the work accepts the price. The money is his, so the decision is his: an administrator
     * and the coordinator read the queue and its paperwork, and neither approves a price the company is not paying for
     * him. The check is who raised the request, not which role is asking.
     */
    @PreAuthorize("!hasRole('DRIVER')")
    @PostMapping("/requests/{id}/approve-price")
    @Transactional
    MaintenanceRequestView approvePrice(@PathVariable UUID id) {
        MaintenanceRequestView v = load(id);
        if (!v.mine()) throw new ConflictException("NOT_ALLOWED: only the person who asked for this work approves its price");
        v = transition(id, "SELECTED", "PRICE_APPROVED", "Price approved", "REQUESTER");
        db.update("update maintenance.requests set price_approved_at=now() where tenant_id=? and id=?", TenantContext.require(), id);
        notifyStep(TenantContext.require(), vendorPeople(TenantContext.require(), v.vendorId()),
                "The price was approved, the work can start", "السعر اتعمد، ابدأ الشغل",
                titleOf(TenantContext.require(), id), titleOf(TenantContext.require(), id), id);
        return load(v.id());
    }

    /** 6. The vendor finishes the work and uploads the after photo. */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/complete")
    @Transactional
    MaintenanceRequestView complete(@PathVariable UUID id, @RequestBody(required = false) MaintenanceCompleteRequest r) {
        var m = lock(id);
        if (!m.status().equals("PRICE_APPROVED")) throw new ConflictException("INVALID_TRANSITION: " + m.status() + " -> DONE");
        assertMyOffer(id);
        db.update("update maintenance.requests set status='DONE',completed_at=now(),completion_photo_url=coalesce(?,completion_photo_url),updated_at=now() "
                + "where tenant_id=? and id=?", r == null ? null : r.photoUrl(), TenantContext.require(), id);
        event(TenantContext.require(), id, "PRICE_APPROVED", "DONE", "Work finished");
        notifyStep(TenantContext.require(), requester(TenantContext.require(), id),
                "The work is done, it needs confirming", "الشغل خلص، محتاج تأكيد",
                titleOf(TenantContext.require(), id), titleOf(TenantContext.require(), id), id);
        return load(id);
    }

    /**
     * 7. The work is confirmed once, by the administrator or by the person who asked for it.
     * Whoever confirms, the other side sees his name and the time, and nobody confirms twice.
     */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/confirm")
    @Transactional
    MaintenanceRequestView confirm(@PathVariable UUID id) {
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
        notifyStep(tenant, financeDesk(tenant), "A confirmed job is waiting to be paid", "شغل اتأكد ومستني دفع",
                titleOf(tenant, id), titleOf(tenant, id), id);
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
    MaintenanceRequestView paid(@PathVariable UUID id) {
        // Who may do it comes first: an office account pressing this was told the request was in the wrong state, which
        // reads like a mistake in the request rather than a door that is not theirs.
        String r = role();
        if (!r.equals("FINANCE") && !r.equals("ADMIN"))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,
                    "FORBIDDEN: only the money desk records the payment of a maintenance job");
        MaintenanceRequestView v = transition(id, "CONFIRMED", "PAID", "Vendor paid", "FINANCE");
        db.update("update maintenance.requests set paid_at=now() where tenant_id=? and id=?", TenantContext.require(), id);
        notifyStep(TenantContext.require(), vendorPeople(TenantContext.require(), v.vendorId()),
                "You were paid for the job", "تم سداد قيمة الشغل",
                titleOf(TenantContext.require(), id), titleOf(TenantContext.require(), id), id);
        return load(v.id());
    }

    /** The states a request can still be refused from: everything up to the agreed price. */
    private static final java.util.Set<String> REJECTABLE =
            java.util.Set.of("REQUESTED", "APPROVED", "DECLINED", "ASSIGNED", "QUOTED", "SELECTED");

    /** The states a request can still be called off from: the same window, before anybody is on the way. */
    private static final java.util.Set<String> CANCELLABLE = REJECTABLE;

    /**
     * Refusing the work. The person who asked for it can refuse it as well as the administrator, but only before the
     * price is approved: once it is, the technician has a job and the way out is a cancellation, not a rejection.
     */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/reject")
    @Transactional
    MaintenanceRequestView reject(@PathVariable UUID id, @RequestBody(required = false) MaintenanceReasonRequest r) {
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
        chargeInspectionFee(tenant, id, reason);
        return load(id);
    }

    /**
     * Calling the work off. The administrator can do it until the technician starts, and the person who raised the
     * request can do it to his own request in the same window - a fault he reported is his to withdraw, and before this
     * he was told "EMPLOYEE cannot move REQUESTED -> CANCELLED" about a request nobody had even seen.
     */
    @PreAuthorize(WRITERS)
    @PostMapping("/requests/{id}/cancel")
    @Transactional
    MaintenanceRequestView cancel(@PathVariable UUID id, @RequestBody(required = false) MaintenanceReasonRequest r) {
        UUID tenant = TenantContext.require();
        UUID me = actor();
        record Locked(UUID id, String status, UUID createdBy) {}
        var m = db.query("select id,status,created_by from maintenance.requests where tenant_id=? and id=? for update",
                (rs, n) -> new Locked(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class)), tenant, id)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("MAINTENANCE_REQUEST_NOT_FOUND"));
        if (!CANCELLABLE.contains(m.status()))
            throw new ConflictException("INVALID_TRANSITION: " + m.status() + " -> CANCELLED; the work is already under way");
        boolean admin = role().equals("ADMIN");
        boolean requester = m.createdBy() != null && m.createdBy().equals(me);
        if (!admin && !requester)
            throw new ConflictException("NOT_ALLOWED: only the person who asked for this work or an administrator can cancel it");
        String reason = r == null ? null : r.reason();
        db.update("update maintenance.requests set status='CANCELLED',reject_reason=?,updated_at=now() where tenant_id=? and id=?", reason, tenant, id);
        event(tenant, id, m.status(), "CANCELLED", reason);
        audit.record(me, "MAINTENANCE_CANCELLED", "MAINTENANCE", id.toString(), "{\"from\":\"" + m.status() + "\",\"by\":\"" + (admin ? "ADMIN" : "REQUESTER") + "\"}");
        chargeInspectionFee(tenant, id, reason);
        return load(id);
    }

    /**
     * The visit happened and the work does not: the workshop is owed the visit's own price, and only when it declared one
     * with its first offer. It goes on the company's account, not on the employee's salary - the fault was the company's
     * building, not his lunch. A job that goes ahead charges nothing here: the work price covers the visit.
     */
    private void chargeInspectionFee(UUID tenant, UUID requestId, String why) {
        List<Object[]> row = db.query("select inspection_fee from maintenance.requests where tenant_id=? and id=?",
                (rs, n) -> new Object[] {rs.getBigDecimal(1)}, tenant, requestId);
        if (row.isEmpty()) return;
        BigDecimal fee = (BigDecimal) row.get(0)[0];
        if (fee == null || fee.signum() <= 0) return;
        String memo = "رسوم معاينة صيانة" + (why == null || why.isBlank() ? "" : " - " + why);
        int charged = db.update("insert into office.company_account_entries(id,tenant_id,kind,amount,ref_type,ref_id,idempotency_key,memo) "
                        + "values (?,?,'INVOICE',?,'MAINTENANCE',?,?,?) on conflict (tenant_id,idempotency_key) do nothing",
                UUID.randomUUID(), tenant, fee, requestId, "maintenance-inspection:" + requestId,
                memo.length() > 300 ? memo.substring(0, 300) : memo);
        if (charged > 0) audit.record(actor(), "MAINTENANCE_INSPECTION_FEE_CHARGED", "MAINTENANCE", requestId.toString(),
                "{\"amount\":\"" + fee.toPlainString() + "\"}");
    }

    // ---- internals

    /**
     * A vendor works the requests assigned to him and no others. An offer row was enough before, so a manager who had
     * ever been invited to a request - or who managed another supplier that had been - could price work that belonged
     * to somebody else, and the price was filed under that somebody else.
     */
    private void assertMyOffer(UUID id) {
        List<UUID> mine = myVendors();
        if (mine.isEmpty()) throw new ConflictException("NOT_ALLOWED: الرفض والتسعير بيتعملوا من المورد صاحب الطلب، وانت مش مورد على الطلب ده");
        Integer assigned = db.queryForObject("select count(*) from maintenance.requests where tenant_id=? and id=? and vendor_id = any(?)",
                Integer.class, TenantContext.require(), id, mine.toArray(new UUID[0]));
        if (assigned == null || assigned == 0) throw new ConflictException("NOT_ALLOWED: الطلب ده متسند لمورد تاني، والرفض بيتعمل من المورد صاحب الطلب");
    }

    private List<MaintenanceOfferView> offers(UUID requestId) {
        return db.query("select o.id,o.vendor_id,coalesce(v.name_ar, v.name, v.name_en),o.amount,o.note,o.status "
                        + "from maintenance.offers o left join vendor.vendors v on v.id=o.vendor_id "
                        + "where o.tenant_id=? and o.request_id=? order by o.created_at",
                (rs, n) -> new MaintenanceOfferView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getBigDecimal(4),
                        rs.getString(5), rs.getString(6)), TenantContext.require(), requestId);
    }

    private MaintenanceRequestView transition(UUID id, String expectedFrom, String to, String note, String onlyRole) {
        var m = lock(id);
        String from = m.status();
        if (expectedFrom != null && !expectedFrom.equals(from)) throw new ConflictException("INVALID_TRANSITION: " + from + " -> " + to);
        String r = role();
        // REQUESTER is the person who raised the work, whatever role his account carries: the caller has already checked
        // that it is his request, and the price he pays is his to accept. Without this branch the state machine answered
        // "EMPLOYEE cannot move SELECTED -> PRICE_APPROVED" and every request stopped at SELECTED.
        boolean allowed = onlyRole == null
                || onlyRole.equals("ADMIN") && r.equals("ADMIN")
                || onlyRole.equals("FINANCE") && (r.equals("FINANCE") || r.equals("ADMIN"))
                || onlyRole.equals("REQUESTER") && !r.equals("DRIVER");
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

    private List<MaintenanceEventView> events(UUID id) {
        return db.query("select from_status,to_status,at,note from maintenance.events where request_id=? order by at", (rs, n) ->
                new MaintenanceEventView(rs.getString(1), rs.getString(2), rs.getObject(3, OffsetDateTime.class), rs.getString(4)), id);
    }

    private MaintenanceRequestView header(java.sql.ResultSet rs, UUID me) throws java.sql.SQLException {
        UUID createdBy = rs.getObject(20, UUID.class);
        return new MaintenanceRequestView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5, UUID.class),
                rs.getString(6), rs.getString(7), rs.getObject(8, UUID.class), rs.getString(9), rs.getString(10), rs.getString(11),
                rs.getBigDecimal(12), rs.getString(13), rs.getObject(14, OffsetDateTime.class), rs.getObject(15, OffsetDateTime.class),
                rs.getString(16), rs.getObject(17, OffsetDateTime.class), rs.getString(18), rs.getObject(19, OffsetDateTime.class),
                me != null && me.equals(createdBy), rs.getObject(23, UUID.class), rs.getString(22), rs.getObject(24, OffsetDateTime.class),
                List.of(), List.of(), rs.getBigDecimal(21));
    }

    private MaintenanceRequestView attach(MaintenanceRequestView v, List<MaintenanceEventView> events) {
        return new MaintenanceRequestView(v.id(), v.title(), v.description(), v.photoUrl(), v.locationId(), v.locationName(), v.locationNote(),
                v.vendorId(), v.vendorName(), v.status(), v.urgency(), v.quoteAmount(), v.quoteNote(), v.scheduledAt(), v.completedAt(),
                v.completionPhotoUrl(), v.paidAt(), v.rejectReason(), v.createdAt(), v.mine(), v.confirmedBy(), v.confirmedByName(),
                v.confirmedAt(), events, offers(v.id()), v.inspectionFee());
    }

    private MaintenanceRequestView load(UUID id) {
        UUID me = actor();
        return db.query(SELECT + "where m.tenant_id=? and m.id=?", (rs, n) -> header(rs, me), TenantContext.require(), id).stream().findFirst()
                .map(h -> attach(h, events(id)))
                .orElseThrow(() -> new NotFoundException("Maintenance request not found"));
    }
}
