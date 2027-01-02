package com.app.office;

import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Products that are not in the catalogue. The office boy proposes a price, the employee approves that exact quotation, only then is
 * anything bought, and only the approved amount can ever reach the employee's tab. A different final price means a new quotation.
 */
@RestController
@RequestMapping("/api/v1/office")
class OfficeRequestController {

    record OfficeRequestCreateRequest(@NotBlank @Size(max = 160) String name, @Size(max = 800) String description, @Min(1) @Max(1000) int quantity, @Size(max = 500) String photoUrl,
                         @Size(max = 500) String note, @NotNull UUID locationId, @Size(max = 300) String locationNote, @NotNull String paymentMethod, @Size(max = 120) String idempotencyKey) {}
    record QuotationRequest(@NotNull @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal total, @Size(max = 300) String note, @Size(max = 300) String alternative) {}
    record ApproveRequest(@NotNull UUID quotationId) {}
    record ReasonRequest(@Size(max = 300) String reason) {}
    record ReadyRequest(@PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal finalTotal) {}
    /** One price offered, with the substitute item it comes with: three of these can stand at once for the person to pick from. */
    record QuotationView(UUID id, int version, BigDecimal total, String note, String status, OffsetDateTime proposedAt, OffsetDateTime decidedAt, String alternative) {}
    record EventView(String from, String to, OffsetDateTime at) {}
    record RequestView(UUID id, UUID employeeId, String employeeName, String name, String description, int quantity, String photoUrl, String note, UUID locationId, String locationName,
                       String locationNote, String paymentMethod, String status, String rejectReason, String alternative, BigDecimal approvedTotal, OffsetDateTime createdAt,
                       OffsetDateTime deliveredAt, List<QuotationView> quotations, List<EventView> events, Integer expectedMinutes, OffsetDateTime expectedAt, boolean free,
                       String purchasePaymentMethod, OffsetDateTime receivedAt) {}

    private static final String SELECT = "select r.id,r.employee_id,e.full_name,r.name,r.description,r.quantity,r.photo_url,r.note,r.location_id,l.name,r.location_note,r.payment_method,r.status,"
            + "r.reject_reason,r.alternative,(select q.total from office.quotations q where q.request_id=r.id and q.status='APPROVED'),r.created_at,r.delivered_at,r.expected_minutes,r.expected_at,r.free,r.purchase_payment_method,r.received_at "
            + "from office.requests r join company.employees e on e.id=r.employee_id join office.locations l on l.id=r.location_id ";

    private final OfficeSupport s;
    /** The company's own calendar: a due date is a day in Cairo, not in whatever zone the server runs in. */
    private final java.time.ZoneId zone;
    private final JdbcTemplate db;

    OfficeRequestController(OfficeSupport s, JdbcTemplate db,
                           @org.springframework.beans.factory.annotation.Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.s = s; this.db = db; this.zone = java.time.ZoneId.of(zone);
    }

    // ---- employee

    @PostMapping("/requests")
    @Transactional
    ResponseEntity<RequestView> create(@Valid @RequestBody OfficeRequestCreateRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        var settings = s.requireEnabled(c.tenant());
        String method = s.requirePaymentMethod(settings, r.paymentMethod());
        if (OfficeSupport.wantsWeek(r.paymentMethod()) && s.lateWeekCash(c.tenant(), c.employeeId()) > 0)
            throw new ConflictException("CREDIT_WEEK_UNSETTLED (CASH_IN_A_WEEK_UNSETTLED): an earlier week's cash is late; settle it or ask an administrator to lift the block");
        s.requireLocation(c.tenant(), r.locationId());
        if (r.photoUrl() != null && !r.photoUrl().isBlank() && !r.photoUrl().startsWith("https://") && !r.photoUrl().startsWith("http://")) throw new DomainException("PHOTO_URL_INVALID: use an http or https link");
        String key = r.idempotencyKey() == null || r.idempotencyKey().isBlank() ? null : r.idempotencyKey().trim();
        UUID id = UUID.randomUUID();
        List<UUID> inserted = db.query("insert into office.requests(id,tenant_id,employee_id,name,description,quantity,photo_url,note,location_id,location_note,payment_method,status,idempotency_key) "
                        + "values (?,?,?,?,?,?,?,?,?,?,?,'REQUESTED',?) on conflict (tenant_id,idempotency_key) do nothing returning id", (rs, n) -> (UUID) rs.getObject(1),
                id, c.tenant(), c.employeeId(), r.name().trim(), r.description(), r.quantity(), r.photoUrl(), r.note(), r.locationId(), r.locationNote(), method, key);
        if (inserted.isEmpty()) {
            UUID first = db.queryForObject("select id from office.requests where tenant_id=? and idempotency_key=?", UUID.class, c.tenant(), key);
            return ResponseEntity.ok(load(c.tenant(), first));
        }
        event(c, id, null, "REQUESTED", null);
        s.audit(c, "OFFICE_REQUEST_CREATED", "OFFICE_REQUEST", id, "{}");
        String who = s.company.findEmployee(c.tenant(), c.employeeId()).map(e -> e.fullName()).orElse("");
        s.notify(c.tenant(), s.providersFor(c.tenant(), r.locationId()), "New product request", "طلب منتج جديد", who + ": " + r.name().trim(), who + ": " + r.name().trim(), "OFFICE_REQUEST", id);
        return ResponseEntity.status(HttpStatus.CREATED).body(load(c.tenant(), id));
    }

    @GetMapping("/requests")
    List<RequestView> mine(@RequestParam(defaultValue = "50") int limit, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        return attach(c.tenant(), db.query(SELECT + "where r.tenant_id=? and r.employee_id=? order by r.created_at desc limit ?", this::header, c.tenant(), c.employeeId(), Math.min(Math.max(limit, 1), 200)));
    }

    @GetMapping("/requests/{id}")
    RequestView one(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        RequestView v = load(c.tenant(), id);
        if (!v.employeeId().equals(c.employeeId()) && !(c.admin() || (c.provider() && visible(c, id)))) throw new NotFoundException("Request not found");
        return v;
    }

    /** The employee agrees to ONE specific quotation. This is the only way a request can reach APPROVED. */
    @PostMapping("/requests/{id}/approve-price")
    @Transactional
    RequestView approvePrice(@PathVariable UUID id, @Valid @RequestBody ApproveRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        var r = lock(c.tenant(), id);
        if (!r.employee().equals(c.employeeId())) throw new NotFoundException("Request not found");
        if (!OfficeRules.requestMove(r.status(), "APPROVED", OfficeRules.Actor.EMPLOYEE)) throw new ConflictException("INVALID_TRANSITION: " + r.status() + " -> APPROVED");
        // Only a price that is still on offer can be approved. One that was replaced is answered as replaced, whatever
        // state the request is in, because the person is looking at a list they can no longer act on.
        List<Object[]> live = db.query("select total,alternative from office.quotations where request_id=? and id=? and status='PROPOSED'",
                (rs, n) -> new Object[]{rs.getBigDecimal(1), rs.getString(2)}, id, body.quotationId());
        if (live.isEmpty()) {
            String was = db.query("select status from office.quotations where request_id=? and id=?", (rs, n) -> rs.getString(1), id, body.quotationId())
                    .stream().findFirst().orElse("gone");
            throw new ConflictException("QUOTATION_OUTDATED: that price is " + was + "; pick one of the live prices");
        }
        BigDecimal total = (BigDecimal) live.get(0)[0];
        String alternative = (String) live.get(0)[1];
        if (r.method().equals("TAB")) s.enforceCreditLimit(c.tenant(), c.employeeId(), total, s.settings(c.tenant()));
        db.update("update office.quotations set status='SUPERSEDED',decided_at=now() where request_id=? and status='PROPOSED' and id<>?", id, body.quotationId());
        db.update("update office.quotations set status='APPROVED',decided_at=now() where id=?", body.quotationId());
        // The substitute item belongs to the price the person accepted, not to whichever came last.
        if (alternative != null) db.update("update office.requests set alternative=? where tenant_id=? and id=?", alternative, c.tenant(), id);
        setStatus(c, id, r.status(), "APPROVED", null);
        s.audit(c, "OFFICE_PRICE_APPROVED", "OFFICE_REQUEST", id, "{\"total\":\"" + total.toPlainString() + "\"}");
        s.notify(c.tenant(), s.providersFor(c.tenant(), r.location()), "Price approved", "الموظف وافق على السعر", total.toPlainString() + " EGP", total.toPlainString() + " جنيه", "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    @PostMapping("/requests/{id}/decline-price")
    @Transactional
    RequestView declinePrice(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        var r = lock(c.tenant(), id);
        if (!r.employee().equals(c.employeeId())) throw new NotFoundException("Request not found");
        if (!OfficeRules.requestMove(r.status(), "UNDER_REVIEW", OfficeRules.Actor.EMPLOYEE)) throw new ConflictException("INVALID_TRANSITION: " + r.status() + " -> UNDER_REVIEW");
        db.update("update office.quotations set status='DECLINED',decided_at=now() where request_id=? and status='PROPOSED'", id);
        setStatus(c, id, r.status(), "UNDER_REVIEW", body == null ? null : body.reason());
        s.audit(c, "OFFICE_PRICE_DECLINED", "OFFICE_REQUEST", id, "{}");
        s.notify(c.tenant(), s.providersFor(c.tenant(), r.location()), "Price declined", "الموظف رفض السعر المقترح", body == null || body.reason() == null ? "" : body.reason(), body == null || body.reason() == null ? "" : body.reason(), "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    @PostMapping("/requests/{id}/cancel")
    @Transactional
    RequestView cancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        var r = lock(c.tenant(), id);
        if (!r.employee().equals(c.employeeId())) throw new NotFoundException("Request not found");
        move(c, r, "CANCELLED", OfficeRules.Actor.EMPLOYEE, body == null ? null : body.reason());
        String what = s.requestSummary(c.tenant(), id);
        s.notify(c.tenant(), s.providersFor(c.tenant(), r.location()), "Request cancelled", "الموظف ألغى الطلب", what, what, "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    @PostMapping("/requests/{id}/receive")
    @Transactional
    RequestView receive(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        var r = lock(c.tenant(), id);
        if (!r.employee().equals(c.employeeId())) throw new NotFoundException("Request not found");
        deliver(c, r, OfficeRules.Actor.EMPLOYEE);
        markReceived(c, r);
        return load(c.tenant(), id);
    }

    /**
     * The employee saying he has the item. The office boy may have handed it over already, in which case the request is
     * already DELIVERED - the receipt is its own fact, so it goes on the timeline and on received_at instead of the press
     * answering 200 over a request that did not change. A second press says it was already confirmed.
     */
    private void markReceived(OfficeSupport.Caller c, Locked r) {
        Integer already = db.queryForObject("select count(*) from office.requests where tenant_id=? and id=? and received_at is not null",
                Integer.class, c.tenant(), r.id());
        if (already != null && already > 0) throw new ConflictException("ALREADY_RECEIVED: you already confirmed you have this");
        db.update("update office.requests set received_at=now(),received_by=?,updated_at=now() where tenant_id=? and id=?",
                c.userId(), c.tenant(), r.id());
        db.update("insert into office.request_events(id,tenant_id,request_id,from_status,to_status,by_user,note) values (?,?,?,?,?,?,?)",
                UUID.randomUUID(), c.tenant(), r.id(), "DELIVERED", "RECEIVED", c.userId(), null);
        s.audit(c, "OFFICE_REQUEST_RECEIVED", "OFFICE_REQUEST", r.id(), "{}");
    }

    // ---- provider

    @GetMapping("/provider/requests")
    List<RequestView> providerRequests(@RequestParam(required = false) String status, @RequestParam(defaultValue = "100") int limit, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staffRead(jwt, auth);
        int max = Math.min(Math.max(limit, 1), 300);
        String f = status == null || status.isBlank() ? null : status.toUpperCase();
        List<RequestView> headers = c.admin() || c.coordinator()
                ? db.query(SELECT + "where r.tenant_id=? and (?::text is null or r.status=?) order by r.created_at desc limit ?", this::header, c.tenant(), f, f, max)
                : db.query(SELECT + "where r.tenant_id=? and (?::text is null or r.status=?) and " + OfficeSupport.providerSees("r") + " order by r.created_at desc limit ?", this::header,
                        c.tenant(), f, f, c.employeeId(), c.employeeId(), max);
        return attach(c.tenant(), headers);
    }

    record ReviewRequest(@Min(1) @Max(10080) Integer expectedMinutes) {}

    /** Reviewing is also the moment the office boy says how long it will take, so "late" has an answer later. */
    @PostMapping("/provider/requests/{id}/review")
    @Transactional
    RequestView review(@PathVariable UUID id, @RequestBody(required = false) ReviewRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var r = staffLock(c, id);
        move(c, r, "UNDER_REVIEW", c.actorForStaff(), null);
        int minutes = body != null && body.expectedMinutes() != null ? body.expectedMinutes() : s.settings(c.tenant()).expectedPrepMinutes();
        db.update("update office.requests set expected_minutes=?,expected_at=now() + (? || ' minutes')::interval where tenant_id=? and id=?",
                minutes, String.valueOf(minutes), c.tenant(), id);
        String what = s.requestSummary(c.tenant(), id);
        s.notify(c.tenant(), List.of(r.employee()), "Your request is being reviewed", "جاري مراجعة طلبك", what + " · " + minutes + " min", what + " · " + minutes + " دقيقة", "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    /** The office boy can close a request nobody answers, instead of it sitting at PRICE_PROPOSED for ever. */
    @PostMapping("/provider/requests/{id}/close")
    @Transactional
    RequestView close(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var r = staffLock(c, id);
        String reason = body == null || body.reason() == null || body.reason().isBlank() ? "No answer from the employee" : body.reason();
        move(c, r, "CANCELLED", c.actorForStaff(), reason);
        db.update("update office.quotations set status='SUPERSEDED',decided_at=now() where request_id=? and status='PROPOSED'", id);
        s.notify(c.tenant(), List.of(r.employee()), "Your request was closed", "تم إغلاق طلبك", reason, reason, "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    /** The company decides it pays for a sourced item, so the employee is not charged for it. */
    @PostMapping("/provider/requests/{id}/free")
    @Transactional
    RequestView markFree(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        // A request that is unavailable, rejected or cancelled has no price to cover: marking it free answered 200 and
        // changed nothing the employee could see.
        var before = lock(c.tenant(), id);
        if (java.util.Set.of("UNAVAILABLE", "REJECTED", "CANCELLED").contains(before.status()))
            throw new ConflictException("REQUEST_CLOSED: the request is " + before.status() + ", so there is nothing to cover");
        db.update("update office.requests set free=true,updated_at=now() where tenant_id=? and id=?", c.tenant(), id);
        s.audit(c, "OFFICE_REQUEST_MARKED_FREE", "OFFICE_REQUEST", id, "{}");
        var r = lock(c.tenant(), id);
        String what = s.requestSummary(c.tenant(), id);
        s.notify(c.tenant(), List.of(r.employee()), "The company covers this item", "الشركة هتتحمل تكلفة الطلب", what + " - you pay nothing", what + " - مش هتدفع حاجة", "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    @PostMapping("/provider/requests/{id}/reject")
    @Transactional
    RequestView reject(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        return finish(jwt, auth, id, "REJECTED", body == null ? null : body.reason(), null, "Request rejected", "تم رفض طلبك");
    }

    @PostMapping("/provider/requests/{id}/unavailable")
    @Transactional
    RequestView unavailable(@PathVariable UUID id, @RequestBody(required = false) QuotationRequestLite body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        return finish(jwt, auth, id, "UNAVAILABLE", body == null ? null : body.reason(), body == null ? null : body.alternative(), "Product unavailable", "المنتج غير متاح");
    }

    /**
     * The item went back after it was delivered - wrong, damaged, not what was asked for. The office boy who bought it
     * says so, or an administrator for him, and the reason is on record: the money he collected for it is the employee's
     * again, and the employee is the one who then says he got it back.
     */
    @PostMapping("/provider/requests/{id}/return")
    @Transactional
    RequestView returned(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var r = staffLock(c, id);
        if (body == null || body.reason() == null || body.reason().isBlank())
            throw new ConflictException("RETURN_REASON_REQUIRED: say why the item went back");
        if ("RETURNED".equals(r.status())) throw new ConflictException("ALREADY_RETURNED: this item already went back");
        if (!OfficeRules.requestMove(r.status(), "RETURNED", c.actorForStaff()))
            throw new ConflictException("INVALID_TRANSITION: " + r.status() + " -> RETURNED (only a delivered item can go back)");
        String reason = body.reason().trim();
        // The office boy stays the one who bought it: an administrator recording the return does not become the buyer.
        setStatus(c, id, r.status(), "RETURNED", reason);
        String what = s.requestSummary(c.tenant(), id);
        s.notify(c.tenant(), List.of(r.employee()), "The item went back", "الصنف رجع",
                what + " - " + reason + ". The office boy has your money; confirm it when he gives it back.", what + " - " + reason, "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    record QuotationRequestLite(@Size(max = 300) String reason, @Size(max = 300) String alternative) {}

    private RequestView finish(Jwt jwt, Authentication auth, UUID id, String to, String reason, String alternative, String titleEn, String titleAr) {
        var c = s.staff(jwt, auth);
        var r = staffLock(c, id);
        move(c, r, to, c.actorForStaff(), reason);
        db.update("update office.requests set reject_reason=?, alternative=? where tenant_id=? and id=?", reason, alternative, c.tenant(), id);
        db.update("update office.quotations set status='SUPERSEDED',decided_at=now() where request_id=? and status='PROPOSED'", id);
        s.notify(c.tenant(), List.of(r.employee()), titleEn, titleAr, reason == null ? "" : reason, reason == null ? "" : reason, "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    /**
     * Proposes a price. Up to three prices stand at once, each with its own substitute item, so the person can compare
     * them and pick one; the others wait beside it instead of being wiped by the newest. A fourth replaces the oldest.
     */
    @PostMapping("/provider/requests/{id}/quotation")
    @Transactional
    RequestView quote(@PathVariable UUID id, @Valid @RequestBody QuotationRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var r = staffLock(c, id);
        if (r.status().equals("REQUESTED")) move(c, r, "UNDER_REVIEW", c.actorForStaff(), null);
        String current = r.status().equals("REQUESTED") ? "UNDER_REVIEW" : r.status();
        // The price as typed: pounds and piastres, checked before anything is rounded.
        BigDecimal price = com.app.shared.Money.typed(body.total(), "the proposed price");
        propose(c, id, current, price, body.note(), body.alternative());
        int live = db.queryForObject("select count(*) from office.quotations where request_id=? and status='PROPOSED'", Integer.class, id);
        s.notify(c.tenant(), List.of(r.employee()), "Price proposed - your approval is needed", "تم اقتراح سعر - محتاج موافقتك",
                price.toPlainString() + " EGP" + (live > 1 ? " - " + live + " prices to choose from" : ""),
                price.toPlainString() + " جنيه" + (live > 1 ? " - عندك " + live + " عروض تختار منهم" : ""),
                "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    record PurchaseRequest(String paymentMethod) {}

    @PostMapping("/provider/requests/{id}/purchase")
    @Transactional
    RequestView purchase(@PathVariable UUID id, @RequestBody(required = false) PurchaseRequest body,
                         @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var r = staffLock(c, id);
        // How the office boy pays the outside vendor: cash now, or the company pays later. Not the employee's choice.
        String purchaseMethod = OfficeSupport.requirePurchaseMethod(body == null ? null : body.paymentMethod());
        db.update("update office.requests set purchase_payment_method=? where tenant_id=? and id=?", purchaseMethod, c.tenant(), id);
        s.audit(c, "OFFICE_REQUEST_PURCHASE_METHOD", "OFFICE_REQUEST", id, "{\"purchasePaymentMethod\":\"" + purchaseMethod + "\"}");
        move(c, r, "PURCHASING", c.actorForStaff(), null);
        String what = s.requestSummary(c.tenant(), id);
        s.notify(c.tenant(), List.of(r.employee()), "We are buying what you asked for", "جاري شراء طلبك", what, what, "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    /** Done buying. If the real price is not the approved one, nothing is finished: the employee gets a new quotation to approve first. */
    @PostMapping("/provider/requests/{id}/ready")
    @Transactional
    RequestView ready(@PathVariable UUID id, @RequestBody(required = false) ReadyRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var r = staffLock(c, id);
        // Only a request that was approved can be finished. Asked about anything else, this says so instead of reading a
        // price that is not there (an empty result is not an exception, it is an answer).
        if (!OfficeRules.requestMove(r.status(), "READY", c.actorForStaff())) throw new ConflictException("INVALID_TRANSITION: " + r.status() + " -> READY");
        List<BigDecimal> approvedPrices = db.query("select total from office.quotations where request_id=? and status='APPROVED'", (rs, n) -> rs.getBigDecimal(1), id);
        BigDecimal approved = approvedPrices.isEmpty() ? null : approvedPrices.get(0);
        if (body != null && body.finalTotal() != null && (approved == null || body.finalTotal().compareTo(approved) != 0)) {
            BigDecimal finalTotal = com.app.shared.Money.typed(body.finalTotal(), "the final price");
            if (finalTotal.signum() <= 0) throw new DomainException("PRICE_INVALID: the final price must be more than zero");
            propose(c, id, r.status(), finalTotal, "The final price differs from the approved one", null);
            db.update("update office.quotations set status='SUPERSEDED',decided_at=now() where request_id=? and status='APPROVED'", id);
            s.notify(c.tenant(), List.of(r.employee()), "The final price changed - please approve it", "السعر النهائي اتغير - محتاج موافقتك", finalTotal.toPlainString() + " EGP", finalTotal.toPlainString() + " جنيه", "OFFICE_REQUEST", id);
            return load(c.tenant(), id);
        }
        move(c, r, "READY", c.actorForStaff(), null);
        String what = s.requestSummary(c.tenant(), id);
        s.notify(c.tenant(), List.of(r.employee()), "Your office order is ready", "طلبك من المكتب جاهز", what + " - the office boy has it", what + " - موجود عند الأوفيس بوي", "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    @PostMapping("/provider/requests/{id}/deliver")
    @Transactional
    RequestView deliverByStaff(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var r = staffLock(c, id);
        deliver(c, r, c.actorForStaff());
        String what = s.requestSummary(c.tenant(), id);
        s.notify(c.tenant(), List.of(r.employee()), "Your office order was delivered", "تم تسليم طلبك من المكتب", what, what, "OFFICE_REQUEST", id);
        return load(c.tenant(), id);
    }

    // ---- internals

    record Locked(UUID id, UUID employee, UUID location, String status, String method) {}

    private Locked lock(UUID tenant, UUID id) {
        return db.query("select id,employee_id,location_id,status,payment_method from office.requests where tenant_id=? and id=? for update",
                (rs, n) -> new Locked(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5)), tenant, id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Request not found"));
    }

    private Locked staffLock(OfficeSupport.Caller c, UUID id) {
        if (!c.admin() && !visible(c, id)) throw new NotFoundException("Request not found");
        return lock(c.tenant(), id);
    }

    private boolean visible(OfficeSupport.Caller c, UUID requestId) {
        if (!c.provider()) return false;
        Integer n = db.queryForObject("select count(*) from office.requests r where r.tenant_id=? and r.id=? and " + OfficeSupport.providerSees("r"), Integer.class, c.tenant(), requestId, c.employeeId(), c.employeeId());
        return n != null && n > 0;
    }

    private void move(OfficeSupport.Caller c, Locked r, String to, OfficeRules.Actor actor, String note) {
        // The second press is not the same action again: it is answered the way a repeated collection is, with a
        // conflict that says the thing already happened.
        if (r.status().equals(to)) throw new ConflictException("ALREADY_" + to + ": the request is already " + to);
        if (!OfficeRules.requestMove(r.status(), to, actor)) throw new ConflictException("INVALID_TRANSITION: " + r.status() + " -> " + to);
        if (actor != OfficeRules.Actor.EMPLOYEE) db.update("update office.requests set provider_employee_id=? where tenant_id=? and id=?", c.employeeId(), c.tenant(), r.id());
        setStatus(c, r.id(), r.status(), to, note);
    }

    private void setStatus(OfficeSupport.Caller c, UUID id, String from, String to, String note) {
        db.update("update office.requests set status=?, updated_at=now(), delivered_at=case when ?='DELIVERED' then now() else delivered_at end where tenant_id=? and id=?", to, to, c.tenant(), id);
        event(c, id, from, to, note);
        s.audit(c, "OFFICE_REQUEST_" + to, "OFFICE_REQUEST", id, "{\"from\":\"" + from + "\"}");
    }

    private void event(OfficeSupport.Caller c, UUID id, String from, String to, String note) {
        db.update("insert into office.request_events(id,tenant_id,request_id,from_status,to_status,by_user,note) values (?,?,?,?,?,?,?)", UUID.randomUUID(), c.tenant(), id, from, to, c.userId(), note);
    }

    /** How many prices can stand in front of the person at the same time. */
    private static final int LIVE_QUOTES = 3;

    private void propose(OfficeSupport.Caller c, UUID id, String fromStatus, BigDecimal total, String note, String alternative) {
        if (!OfficeRules.requestMove(fromStatus, "PRICE_PROPOSED", OfficeRules.Actor.PROVIDER)) throw new ConflictException("INVALID_TRANSITION: " + fromStatus + " -> PRICE_PROPOSED");
        // The three choices are the point: a new price does not wipe the others, it takes its place beside them. Only
        // when a fourth arrives does the oldest of the live ones step aside.
        List<UUID> live = db.query("select id from office.quotations where request_id=? and status='PROPOSED' order by version",
                (rs, n) -> rs.getObject(1, UUID.class), id);
        for (int i = 0; i + LIVE_QUOTES <= live.size(); i++) {
            db.update("update office.quotations set status='SUPERSEDED',decided_at=now() where id=?", live.get(i));
        }
        int version = db.queryForObject("select coalesce(max(version),0)+1 from office.quotations where request_id=?", Integer.class, id);
        db.update("insert into office.quotations(id,tenant_id,request_id,version,total,note,status,proposed_by,alternative) values (?,?,?,?,?,?,'PROPOSED',?,?)",
                UUID.randomUUID(), c.tenant(), id, version, OfficeSupport.money(total), note, c.userId(), alternative);
        db.update("update office.requests set provider_employee_id=?, updated_at=now() where tenant_id=? and id=?", c.employeeId(), c.tenant(), id);
        setStatus(c, id, fromStatus, "PRICE_PROPOSED", null);
        s.audit(c, "OFFICE_PRICE_PROPOSED", "OFFICE_REQUEST", id, "{\"total\":\"" + OfficeSupport.money(total).toPlainString() + "\",\"version\":" + version + "}");
    }

    /**
     * Hand-over. Only the quotation the employee approved can be charged: no approved price, no charge. The charge and the immediate payment
     * carry fixed keys, so retrying the request can never post them twice.
     */
    private void deliver(OfficeSupport.Caller c, Locked r, OfficeRules.Actor actor) {
        // Two people confirm the same handover: the office boy hands it over and the employee says he has it. The same
        // hand pressing twice is a conflict; the other hand confirming the same fact is not, and must not look like an
        // error on a screen about something that already happened.
        if ("DELIVERED".equals(r.status())) {
            List<UUID> by = db.query("select by_user from office.request_events where request_id=? and to_status='DELIVERED' order by at desc limit 1",
                    (rs, n) -> rs.getObject(1, UUID.class), r.id());
            if (!by.isEmpty() && c.userId().equals(by.get(0))) throw new ConflictException("ALREADY_DELIVERED: you already marked this delivered");
            return;
        }
        BigDecimal total = db.query("select total from office.quotations where request_id=? and status='APPROVED'", (rs, n) -> rs.getBigDecimal(1), r.id()).stream().findFirst()
                .orElseThrow(() -> new ConflictException("NO_APPROVED_PRICE: the employee has not approved a price"));
        boolean free = Boolean.TRUE.equals(db.queryForObject("select free from office.requests where tenant_id=? and id=?", Boolean.class, c.tenant(), r.id()));
        move(c, r, "DELIVERED", actor, null);
        if (free) {
            // the company covers it, so what the office boy paid is owed back to him rather than lost
            UUID provider = db.query("select provider_employee_id from office.requests where tenant_id=? and id=?", (rs, n) -> (UUID) rs.getObject(1), c.tenant(), r.id()).stream().findFirst().orElse(null);
            if (provider != null && total.signum() > 0) {
                db.update("insert into office.provider_reimbursements(id,tenant_id,provider_employee_id,request_id,amount,status) values (?,?,?,?,?,'DUE') on conflict (tenant_id,request_id) do nothing",
                        UUID.randomUUID(), c.tenant(), provider, r.id(), total);
                s.notify(c.tenant(), List.of(provider), "The company owes you for this item", "الشركة عليها تكلفة الطلب ده", total.toPlainString() + " EGP", total.toPlainString() + " جنيه", "OFFICE_REQUEST", r.id());
            }
            return;                            // nothing reaches the employee's tab
        }
        if (!"TAB".equals(r.method())) {
            // Cash, or a week: the office boy is the payee, exactly as for something bought from the catalogue. The
            // company tab is not involved, so it must not be charged either.
            UUID provider = db.query("select provider_employee_id from office.requests where tenant_id=? and id=?",
                    (rs, n) -> (UUID) rs.getObject(1), c.tenant(), r.id()).stream().findFirst().orElse(null);
            if (provider == null) throw new ConflictException("NO_PROVIDER: nobody is recorded as having bought this");
            java.time.LocalDate due = r.method().equals("CREDIT_WEEK") ? s.dueDate(s.settings(c.tenant()), "WEEK")
                    : java.time.LocalDate.now(zone);
            s.providerCreditForRequest(c.tenant(), r.employee(), provider, r.id(), total, r.method(), due, c.userId());
            s.recordPlatformFee(c.tenant(), "PROVIDER", "REQUEST", r.id(), total, s.settings(c.tenant()).platformRateProvider());
            s.notify(c.tenant(), List.of(r.employee()), r.method().equals("CASH") ? "Pay the office boy in cash" : "Your request is on credit with the office boy",
                    r.method().equals("CASH") ? "ادفع تمن طلبك كاش للأوفيس بوي" : "طلبك آجل عند الأوفيس بوي", OfficeSupport.money(total).toPlainString() + " EGP",
                    OfficeSupport.money(total).toPlainString() + " جنيه", "OFFICE_REQUEST", r.id());
            return;
        }
        s.lockAccount(c.tenant(), r.employee());
        s.postCharge(c.tenant(), r.employee(), total, "REQUEST", r.id(), "request:" + r.id() + ":charge", c.userId(), "Product request");
    }

    // ---- reading

    private RequestView header(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new RequestView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getString(7), rs.getString(8), (UUID) rs.getObject(9),
                rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13), rs.getString(14), rs.getString(15), rs.getBigDecimal(16), rs.getObject(17, OffsetDateTime.class),
                rs.getObject(18, OffsetDateTime.class), List.of(), List.of(), rs.getObject(19, Integer.class), rs.getObject(20, OffsetDateTime.class), rs.getBoolean(21), rs.getString(22),
                rs.getObject(23, OffsetDateTime.class));
    }

    RequestView load(UUID tenant, UUID id) {
        List<RequestView> found = attach(tenant, db.query(SELECT + "where r.tenant_id=? and r.id=?", this::header, tenant, id));
        if (found.isEmpty()) throw new NotFoundException("Request not found");
        return found.get(0);
    }

    private List<RequestView> attach(UUID tenant, List<RequestView> headers) {
        if (headers.isEmpty()) return headers;
        String marks = headers.stream().map(h -> "?").collect(Collectors.joining(","));
        Object[] ids = headers.stream().map(RequestView::id).toArray();
        Map<UUID, List<QuotationView>> quotes = new LinkedHashMap<>();
        db.query("select request_id,id,version,total,note,status,proposed_at,decided_at,alternative from office.quotations where request_id in (" + marks + ") order by version",
                rs -> { quotes.computeIfAbsent((UUID) rs.getObject(1), k -> new ArrayList<>()).add(new QuotationView((UUID) rs.getObject(2), rs.getInt(3), OfficeSupport.money(rs.getBigDecimal(4)), rs.getString(5), rs.getString(6),
                        rs.getObject(7, OffsetDateTime.class), rs.getObject(8, OffsetDateTime.class), rs.getString(9))); }, ids);
        Map<UUID, List<EventView>> events = new LinkedHashMap<>();
        db.query("select request_id,from_status,to_status,at from office.request_events where request_id in (" + marks + ") order by at",
                rs -> { events.computeIfAbsent((UUID) rs.getObject(1), k -> new ArrayList<>()).add(new EventView(rs.getString(2), rs.getString(3), rs.getObject(4, OffsetDateTime.class))); }, ids);
        return headers.stream().map(h -> new RequestView(h.id(), h.employeeId(), h.employeeName(), h.name(), h.description(), h.quantity(), h.photoUrl(), h.note(), h.locationId(), h.locationName(),
                h.locationNote(), h.paymentMethod(), h.status(), h.rejectReason(), h.alternative(), h.approvedTotal() == null ? null : OfficeSupport.money(h.approvedTotal()), h.createdAt(), h.deliveredAt(),
                quotes.getOrDefault(h.id(), List.of()), events.getOrDefault(h.id(), List.of()), h.expectedMinutes(), h.expectedAt(), h.free(), h.purchasePaymentMethod(),
                h.receivedAt())).toList();
    }
}
