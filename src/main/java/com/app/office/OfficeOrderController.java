package com.app.office;

import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Orders for products that are in the catalogue: the employee places and follows them, the office boy (provider) works them through to delivery. */
@RestController
@RequestMapping("/api/v1/office")
class OfficeOrderController {

    record ItemRequest(@NotNull UUID productId, @Min(1) @Max(100) int quantity) {}
    record PlaceOrderRequest(@NotEmpty @Size(max = 50) List<@Valid ItemRequest> items, @NotNull UUID locationId, @Size(max = 300) String locationNote,
                             @NotNull String paymentMethod, @Size(max = 8) String creditTerm, @Size(max = 500) String note, @Size(max = 120) String idempotencyKey) {}
    record ReasonRequest(@Size(max = 300) String reason) {}
    record ItemView(UUID productId, String name, BigDecimal unitPrice, int quantity, BigDecimal lineTotal, boolean free) {}
    record EventView(String from, String to, OffsetDateTime at) {}
    record HandoverRequest(@Size(max = 500) String photoUrl, @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal collectedAmount) {}
    record OrderView(UUID id, UUID employeeId, String employeeName, String status, String paymentMethod, BigDecimal subtotal, BigDecimal total, String note, UUID locationId,
                     String locationName, String locationNote, String rejectReason, OffsetDateTime createdAt, OffsetDateTime acceptedAt, OffsetDateTime readyAt, OffsetDateTime deliveredAt,
                     String deliveryPhotoUrl, BigDecimal collectedAmount, OffsetDateTime collectedAt, java.time.LocalDate dueDate,
                     List<ItemView> items, List<EventView> events) {}

    private static final String SELECT = "select o.id,o.employee_id,e.full_name,o.status,o.payment_method,o.subtotal,o.total,o.note,o.location_id,l.name,o.location_note,o.reject_reason,"
            + "o.created_at,o.accepted_at,o.ready_at,o.delivered_at,o.delivery_photo_url,o.collected_amount,o.collected_at,o.due_date from office.orders o join company.employees e on e.id=o.employee_id join office.locations l on l.id=o.location_id ";

    private final OfficeSupport s;
    /** The company's own calendar: a due date is a day in Cairo, not in whatever zone the server runs in. */
    private final java.time.ZoneId zone;
    private final JdbcTemplate db;

    OfficeOrderController(OfficeSupport s, JdbcTemplate db,
                           @org.springframework.beans.factory.annotation.Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.s = s; this.db = db; this.zone = java.time.ZoneId.of(zone);
    }

    // ---- employee

    @PostMapping("/orders")
    @Transactional
    org.springframework.http.ResponseEntity<OrderView> place(@Valid @RequestBody PlaceOrderRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        var settings = s.requireEnabled(c.tenant());
        String method = s.requirePaymentMethod(settings, r.paymentMethod());
        if (OfficeSupport.wantsWeek(r.paymentMethod()) && s.lateWeekCash(c.tenant(), c.employeeId()) > 0)
            throw new ConflictException("CREDIT_WEEK_UNSETTLED (CASH_IN_A_WEEK_UNSETTLED): an earlier week's cash is late; settle it or ask an administrator to lift the block");
        s.requireLocation(c.tenant(), r.locationId());

        // a retry with the same key gets the first order back instead of a second one
        String key = r.idempotencyKey() == null || r.idempotencyKey().isBlank() ? null : r.idempotencyKey().trim();
        if (key != null) {
            List<UUID> existing = db.query("select id from office.orders where tenant_id=? and idempotency_key=? and employee_id=?", (rs, n) -> (UUID) rs.getObject(1), c.tenant(), key, c.employeeId());
            if (!existing.isEmpty()) return org.springframework.http.ResponseEntity.ok(load(c.tenant(), existing.get(0)));
        }

        // one line per product, prices from the catalogue (never from the request), in a fixed order so two orders never wait on each other
        Map<UUID, Integer> wanted = new LinkedHashMap<>();
        for (ItemRequest i : r.items()) wanted.merge(i.productId(), i.quantity(), Integer::sum);
        List<UUID> ids = wanted.keySet().stream().sorted(Comparator.comparing(UUID::toString)).toList();
        record P(UUID id, String name, BigDecimal price, boolean available, boolean free) {}
        List<P> products = new ArrayList<>();
        for (UUID id : ids) {
            products.add(db.query("select id,name,price,available,free from office.products where tenant_id=? and id=?", (rs, n) -> new P((UUID) rs.getObject(1), rs.getString(2), rs.getBigDecimal(3), rs.getBoolean(4), rs.getBoolean(5)), c.tenant(), id)
                    .stream().findFirst().orElseThrow(() -> new NotFoundException("Product not found")));
        }
        BigDecimal total = BigDecimal.ZERO;
        for (P p : products) {
            if (!p.available()) throw new ConflictException("PRODUCT_UNAVAILABLE: " + p.name());
            // a free item is the company's: it still takes stock, but it never reaches the employee's tab
            if (!p.free()) total = total.add(p.price().multiply(BigDecimal.valueOf(wanted.get(p.id()))));
        }
        total = OfficeSupport.money(total);
        if (method.equals("TAB")) s.enforceCreditLimit(c.tenant(), c.employeeId(), total, settings);
        java.time.LocalDate due = null;
        if (method.equals("CREDIT_WEEK")) {
            String term = r.creditTerm() == null || r.creditTerm().isBlank() ? (settings.allowCreditWeek() ? "WEEK" : "MONTH") : r.creditTerm().toUpperCase();
            if (term.equals("WEEK") && !settings.allowCreditWeek()) throw new ConflictException("CREDIT_TERM_NOT_ALLOWED: WEEK");
            if (term.equals("MONTH") && !settings.allowCreditMonth()) throw new ConflictException("CREDIT_TERM_NOT_ALLOWED: MONTH");
            due = s.dueDate(settings, term);
        }

        UUID orderId = UUID.randomUUID();
        List<UUID> inserted = db.query("insert into office.orders(id,tenant_id,employee_id,location_id,location_note,status,payment_method,subtotal,total,note,idempotency_key,due_date) "
                        + "values (?,?,?,?,?,'PENDING',?,?,?,?,?,?) on conflict (tenant_id,idempotency_key) do nothing returning id", (rs, n) -> (UUID) rs.getObject(1),
                orderId, c.tenant(), c.employeeId(), r.locationId(), r.locationNote(), method, total, total, r.note(), key, due);
        if (inserted.isEmpty()) {   // another request with the same key won the race
            UUID first = db.queryForObject("select id from office.orders where tenant_id=? and idempotency_key=?", UUID.class, c.tenant(), key);
            return org.springframework.http.ResponseEntity.ok(load(c.tenant(), first));
        }
        for (P p : products) {
            int q = wanted.get(p.id());
            db.update("insert into office.order_items(id,tenant_id,order_id,product_id,name,unit_price,quantity,line_total,free) values (?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(), c.tenant(), orderId, p.id(), p.name(), p.price(), q, p.free() ? OfficeSupport.money(BigDecimal.ZERO) : OfficeSupport.money(p.price().multiply(BigDecimal.valueOf(q))), p.free());
            s.deductStock(c.tenant(), p.id(), q, "ORDER", orderId, c.userId(), r.locationId());      // fails the whole order if there is not enough
        }
        db.update("insert into office.order_events(id,tenant_id,order_id,to_status,by_user) values (?,?,?,'PENDING',?)", UUID.randomUUID(), c.tenant(), orderId, c.userId());
        s.audit(c, "OFFICE_ORDER_PLACED", "OFFICE_ORDER", orderId, "{\"total\":\"" + total.toPlainString() + "\",\"method\":\"" + method + "\"}");
        String who = s.company.findEmployee(c.tenant(), c.employeeId()).map(e -> e.fullName()).orElse("");
        s.notify(c.tenant(), s.providersFor(c.tenant(), r.locationId()), "New office order", "طلب مكتبي جديد", who + " · " + total.toPlainString() + " EGP", who + " · " + total.toPlainString() + " جنيه", "OFFICE_ORDER", orderId);
        return org.springframework.http.ResponseEntity.status(HttpStatus.CREATED).body(load(c.tenant(), orderId));
    }

    @GetMapping("/orders")
    List<OrderView> mine(@RequestParam(defaultValue = "50") int limit, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        return attach(c.tenant(), db.query(SELECT + "where o.tenant_id=? and o.employee_id=? order by o.created_at desc limit ?", this::header, c.tenant(), c.employeeId(), Math.min(Math.max(limit, 1), 200)));
    }

    @GetMapping("/orders/{id}")
    OrderView one(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        OrderView o = load(c.tenant(), id);
        if (!o.employeeId().equals(c.employeeId()) && !(c.admin() || (c.provider() && visible(c, id)))) throw new NotFoundException("Order not found");
        return o;
    }

    @PostMapping("/orders/{id}/cancel")
    @Transactional
    OrderView cancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        return move(s.caller(jwt, auth), id, "CANCELLED", OfficeRules.Actor.EMPLOYEE, r == null ? null : r.reason());
    }

    @PostMapping("/orders/{id}/receive")
    @Transactional
    OrderView receive(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        return move(s.caller(jwt, auth), id, "DELIVERED", OfficeRules.Actor.EMPLOYEE, null);
    }

    // ---- provider

    @GetMapping("/provider/orders")
    List<OrderView> providerOrders(@RequestParam(required = false) String status, @RequestParam(defaultValue = "100") int limit, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staffRead(jwt, auth);
        int max = Math.min(Math.max(limit, 1), 300);
        String statusFilter = status == null || status.isBlank() ? null : status.toUpperCase();
        List<OrderView> headers = c.admin() || c.coordinator()
                ? db.query(SELECT + "where o.tenant_id=? and (?::text is null or o.status=?) order by o.created_at desc limit ?", this::header, c.tenant(), statusFilter, statusFilter, max)
                : db.query(SELECT + "where o.tenant_id=? and (?::text is null or o.status=?) and " + OfficeSupport.providerSees("o") + " and o.employee_id <> ? order by o.created_at desc limit ?", this::header,
                        c.tenant(), statusFilter, statusFilter, c.employeeId(), c.employeeId(), c.employeeId(), max);
        return attach(c.tenant(), headers);
    }

    @PostMapping("/provider/orders/{id}/accept")
    @Transactional
    OrderView accept(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) { return staffMove(jwt, auth, id, "ACCEPTED", null); }

    @PostMapping("/provider/orders/{id}/reject")
    @Transactional
    OrderView reject(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) { return staffMove(jwt, auth, id, "REJECTED", r == null ? null : r.reason()); }

    @PostMapping("/provider/orders/{id}/prepare")
    @Transactional
    OrderView prepare(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) { return staffMove(jwt, auth, id, "PREPARING", null); }

    @PostMapping("/provider/orders/{id}/ready")
    @Transactional
    OrderView ready(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) { return staffMove(jwt, auth, id, "READY_FOR_DELIVERY", null); }

    @PostMapping("/provider/orders/{id}/dispatch")
    @Transactional
    OrderView dispatch(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) { return staffMove(jwt, auth, id, "OUT_FOR_DELIVERY", null); }

    /** Delivery is the handover: the photo proves it happened, and the collected amount is the cash the office boy actually took. */
    @PostMapping("/provider/orders/{id}/deliver")
    @Transactional
    OrderView deliver(@PathVariable UUID id, @RequestBody(required = false) HandoverRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        if (body != null) {
            var c = s.staff(jwt, auth);
            db.update("update office.orders set delivery_photo_url=coalesce(?,delivery_photo_url),collected_amount=coalesce(?,collected_amount),"
                            + "collected_at=case when ?::numeric is null then collected_at else now() end where tenant_id=? and id=?",
                    body.photoUrl(), body.collectedAmount(), body.collectedAmount(), c.tenant(), id);
        }
        return staffMove(jwt, auth, id, "DELIVERED", null);
    }

    @PostMapping("/provider/orders/{id}/cancel")
    @Transactional
    OrderView staffCancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) { return staffMove(jwt, auth, id, "CANCELLED", r == null ? null : r.reason()); }

    private OrderView staffMove(Jwt jwt, Authentication auth, UUID id, String to, String note) {
        var c = s.staff(jwt, auth);
        return move(c, id, to, c.actorForStaff(), note);
    }

    // ---- the one place an order changes state

    OrderView move(OfficeSupport.Caller c, UUID id, String to, OfficeRules.Actor actor, String note) {
        var row = db.query("select employee_id,location_id,status,payment_method,total from office.orders where tenant_id=? and id=? for update",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getBigDecimal(5)}, c.tenant(), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Order not found"));
        UUID owner = (UUID) row[0], location = (UUID) row[1];
        String from = (String) row[2], method = (String) row[3];
        BigDecimal total = (BigDecimal) row[4];
        if (actor == OfficeRules.Actor.EMPLOYEE) {
            if (!owner.equals(c.employeeId())) throw new NotFoundException("Order not found");
        } else if (!c.admin() && !visible(c, id)) {
            throw new NotFoundException("Order not found");
        }
        // The second press is not the same action again: it is answered the way a repeated collection is, with a
        // conflict that names what already happened. But the other party confirming the same handover - the office boy
        // marks it delivered and the employee says he has it - is the same fact, not a double tap, so it is not an error.
        if (from.equals(to)) {
            // A hand-over that already happened is answered with what happened, whoever presses: a silent 200 left the
            // second press looking as if it had recorded something new.
            List<UUID> by = db.query("select by_user from office.order_events where order_id=? and to_status=? order by at desc limit 1",
                    (rs, n) -> rs.getObject(1, UUID.class), id, to);
            if (!by.isEmpty() && c.userId().equals(by.get(0))) throw new ConflictException("ALREADY_" + to + ": you already moved this order to " + to);
            throw new ConflictException("ALREADY_" + to + ": this order is already " + to);
        }
        if (!OfficeRules.orderMove(from, to, actor)) throw new ConflictException("INVALID_TRANSITION: " + from + " -> " + to);

        db.update("update office.orders set status=?, provider_employee_id=case when ?='ACCEPTED' then ? else provider_employee_id end, reject_reason=case when ?='REJECTED' then ? else reject_reason end,"
                        + "accepted_at=case when ?='ACCEPTED' then now() else accepted_at end, ready_at=case when ?='READY_FOR_DELIVERY' then now() else ready_at end,"
                        + "delivered_at=case when ?='DELIVERED' then now() else delivered_at end, cancelled_at=case when ?='CANCELLED' then now() else cancelled_at end where tenant_id=? and id=?",
                to, to, actor == OfficeRules.Actor.EMPLOYEE ? null : c.employeeId(), to, note, to, to, to, to, c.tenant(), id);
        db.update("insert into office.order_events(id,tenant_id,order_id,from_status,to_status,by_user,note) values (?,?,?,?,?,?,?)", UUID.randomUUID(), c.tenant(), id, from, to, c.userId(), note);
        s.audit(c, "OFFICE_ORDER_" + to, "OFFICE_ORDER", id, "{\"from\":\"" + from + "\"}");

        if (to.equals("CANCELLED") || to.equals("REJECTED")) {
            db.query("select product_id,quantity from office.order_items where order_id=? order by product_id", (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getInt(2)}, id)
                    .forEach(i -> s.restoreStock(c.tenant(), (UUID) i[0], (Integer) i[1], "CANCEL_RESTORE", "ORDER", id, c.userId()));     // nothing is owed for an order that did not happen
        }
        if (to.equals("DELIVERED") && total.signum() > 0 && (method.equals("CASH") || method.equals("CREDIT_WEEK"))) {
            // the office boy is the payee here, so this never touches the company tab
            // A cash order has no due date, and a stream of one null is not an Optional: read the row as a list, not as
            // a stream of values, or a null due date throws instead of meaning "due today".
            List<Object[]> owed = db.query("select provider_employee_id,due_date from office.orders where tenant_id=? and id=?",
                    (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, java.time.LocalDate.class)}, c.tenant(), id);
            UUID provider = owed.isEmpty() ? null : (UUID) owed.get(0)[0];
            if (provider != null) {
                java.time.LocalDate due = owed.isEmpty() ? null : (java.time.LocalDate) owed.get(0)[1];
                s.providerCredit(c.tenant(), owner, provider, id, total, method, due == null ? java.time.LocalDate.now(zone) : due, c.userId());
                s.recordPlatformFee(c.tenant(), "PROVIDER", "ORDER", id, total, s.settings(c.tenant()).platformRateProvider());
                s.notify(c.tenant(), List.of(owner), method.equals("CASH") ? "Cash recorded for your order" : "Your order is on credit with the office boy",
                        method.equals("CASH") ? "تم تسجيل كاش طلبك" : "طلبك آجل عند الأوفيس بوي",
                        OfficeSupport.money(total).toPlainString() + " EGP" + (method.equals("CASH") ? "" : " - due " + (owed.isEmpty() || owed.get(0)[1] == null ? "today" : owed.get(0)[1])),
                        OfficeSupport.money(total).toPlainString() + " جنيه" + (method.equals("CASH") ? "" : " - الاستحقاق " + (owed.isEmpty() || owed.get(0)[1] == null ? "النهاردة" : owed.get(0)[1])),
                        "OFFICE_ORDER", id);
            }
        } else if (to.equals("DELIVERED") && total.signum() > 0) {
            s.lockAccount(c.tenant(), owner);
            UUID charge = s.postCharge(c.tenant(), owner, total, "ORDER", id, "order:" + id + ":charge", c.userId(), "Office order");
            s.recordPlatformFee(c.tenant(), "COMPANY", "ORDER", id, total, s.settings(c.tenant()).platformRateCompany());
            if (method.equals("CASH")) s.recordPayment(c.tenant(), owner, total, "CASH", c.userId(), "Paid on delivery", "order:" + id + ":immediate", charge);
        }
        notifyStatus(c, owner, location, id, from, to, actor);
        return load(c.tenant(), id);
    }

    /**
     * The order's own status, worded once. It goes out as ORDER_STATUS with the order's state, so the person reads the
     * same sentence whether the order came from a restaurant or from the office boy, and the body names the items and
     * the place instead of arriving empty.
     */
    private void notifyStatus(OfficeSupport.Caller c, UUID owner, UUID location, UUID id, String from, String to, OfficeRules.Actor actor) {
        String summary = s.orderSummary(c.tenant(), id);
        String where = s.locationName(c.tenant(), location);
        if (actor != OfficeRules.Actor.EMPLOYEE || !to.equals("CANCELLED")) {
            s.notifyStatus(c.tenant(), List.of(owner), to, summary, where, "OFFICE_ORDER", id);
        }
        if (actor == OfficeRules.Actor.EMPLOYEE) {
            String what = to.equals("DELIVERED") ? "received by the employee" : "cancelled by the employee";
            String whatAr = to.equals("DELIVERED") ? "الموظف أكد استلام الطلب" : "الموظف ألغى الطلب";
            s.notify(c.tenant(), s.providersFor(c.tenant(), location), "Order " + what, whatAr,
                    summary + (where.isBlank() ? "" : " · " + where), summary + (where.isBlank() ? "" : " · " + where), "OFFICE_ORDER", id);
        }
    }

    private boolean visible(OfficeSupport.Caller c, UUID orderId) {
        if (!c.provider()) return false;
        Integer n = db.queryForObject("select count(*) from office.orders o where o.tenant_id=? and o.id=? and " + OfficeSupport.providerSees("o"), Integer.class, c.tenant(), orderId, c.employeeId(), c.employeeId());
        return n != null && n > 0;
    }

    // ---- reading

    private OrderView header(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new OrderView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getString(5), OfficeSupport.money(rs.getBigDecimal(6)), OfficeSupport.money(rs.getBigDecimal(7)), rs.getString(8),
                (UUID) rs.getObject(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getObject(13, OffsetDateTime.class), rs.getObject(14, OffsetDateTime.class),
                rs.getObject(15, OffsetDateTime.class), rs.getObject(16, OffsetDateTime.class), rs.getString(17), rs.getBigDecimal(18), rs.getObject(19, OffsetDateTime.class), rs.getObject(20, java.time.LocalDate.class), List.of(), List.of());
    }

    OrderView load(UUID tenant, UUID id) {
        List<OrderView> found = attach(tenant, db.query(SELECT + "where o.tenant_id=? and o.id=?", this::header, tenant, id));
        if (found.isEmpty()) throw new NotFoundException("Order not found");
        return found.get(0);
    }

    private List<OrderView> attach(UUID tenant, List<OrderView> headers) {
        if (headers.isEmpty()) return headers;
        String marks = headers.stream().map(h -> "?").collect(Collectors.joining(","));
        Object[] ids = headers.stream().map(OrderView::id).toArray();
        Map<UUID, List<ItemView>> items = new LinkedHashMap<>();
        db.query("select order_id,product_id,name,unit_price,quantity,line_total,free from office.order_items where order_id in (" + marks + ") order by name",
                rs -> { items.computeIfAbsent((UUID) rs.getObject(1), k -> new ArrayList<>()).add(new ItemView((UUID) rs.getObject(2), rs.getString(3), OfficeSupport.money(rs.getBigDecimal(4)), rs.getInt(5), OfficeSupport.money(rs.getBigDecimal(6)), rs.getBoolean(7))); }, ids);
        Map<UUID, List<EventView>> events = new LinkedHashMap<>();
        db.query("select order_id,from_status,to_status,at from office.order_events where order_id in (" + marks + ") order by at",
                rs -> { events.computeIfAbsent((UUID) rs.getObject(1), k -> new ArrayList<>()).add(new EventView(rs.getString(2), rs.getString(3), rs.getObject(4, OffsetDateTime.class))); }, ids);
        return headers.stream().map(h -> new OrderView(h.id(), h.employeeId(), h.employeeName(), h.status(), h.paymentMethod(), h.subtotal(), h.total(), h.note(), h.locationId(), h.locationName(),
                h.locationNote(), h.rejectReason(), h.createdAt(), h.acceptedAt(), h.readyAt(), h.deliveredAt(), h.deliveryPhotoUrl(), h.collectedAmount(), h.collectedAt(), h.dueDate(), items.getOrDefault(h.id(), List.of()), events.getOrDefault(h.id(), List.of()))).toList();
    }
}
