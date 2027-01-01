package com.app.catering;

import com.app.shared.Money;
import com.app.shared.TenantContext;
import com.app.shared.web.MoneyDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Catering for an occasion: the coordinator asks suppliers for a price per person, picks one, the company approves it,
 * and the food is received against an invoice in the company's name. None of this touches an employee's allowance —
 * a catering event is the company's own spend, so there is no wallet charge and no amount on any employee.
 */
@RestController
@RequestMapping("/api/v1/catering")
class CateringController {

    private static final String COORD = "hasAnyRole('SERVICE_COORDINATOR','COMPANY_ADMIN')";
    /** Whoever receives goods for the company: the office boy takes deliveries too, not only the coordinator. */
    private static final String RECEIVER = "hasAnyRole('SERVICE_COORDINATOR','COMPANY_ADMIN','OFFICE_PROVIDER')";

    record OfferView(UUID id, UUID vendorId, String vendorName, MoneyDto perPerson, MoneyDto total, String menuSummary, boolean selected) {}

    record EventView(UUID id, String title, LocalDate date, int headcount, MoneyDto perPersonBudget, String status,
                     String vendorName, UUID offerId, MoneyDto offerTotal, String invoiceNumber, String approvedBy,
                     OffsetDateTime approvedAt, OffsetDateTime receivedAt, List<OfferView> offers) {}

    record CreateEvent(@NotBlank @Size(max = 160) String title, @NotNull LocalDate date, @Positive int headcount,
                       @NotNull @DecimalMin("0.00") BigDecimal perPersonBudget) {}

    record CreateOffer(@NotNull UUID vendorId, @NotNull @DecimalMin("0.00") BigDecimal perPerson,
                       @Size(max = 1000) String menuSummary) {}

    private final JdbcTemplate db;

    CateringController(JdbcTemplate db) { this.db = db; }

    /** Catering is the coordinator's work: a price per person, an offer, an invoice. Not for every role in the company. */
    @GetMapping("/events")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('SERVICE_COORDINATOR','COMPANY_ADMIN','SUPER_ADMIN')")
    List<EventView> list() {
        UUID tenant = TenantContext.require();
        return db.query("select id from catering.events where tenant_id=? order by event_date desc",
                (rs, n) -> rs.getObject(1, UUID.class), tenant).stream().map(this::one).toList();
    }

    @GetMapping("/events/{id}")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('SERVICE_COORDINATOR','COMPANY_ADMIN','SUPER_ADMIN')")
    EventView get(@PathVariable UUID id) { return one(id); }

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(COORD)
    EventView create(@Valid @RequestBody CreateEvent r) {
        UUID tenant = TenantContext.require();
        UUID id = UUID.randomUUID();
        db.update("insert into catering.events(id,tenant_id,title,event_date,headcount,per_person_budget,status) values(?,?,?,?,?,?,'DRAFT')",
                id, tenant, r.title().trim(), r.date(), r.headcount(), r.perPersonBudget());
        return one(id);
    }

    /** A supplier's price for the event. The total is the price per person times the head count, not a typed number. */
    @PostMapping("/events/{id}/offers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(COORD)
    @Transactional
    EventView addOffer(@PathVariable UUID id, @Valid @RequestBody CreateOffer r) {
        UUID tenant = TenantContext.require();
        EventView event = one(id);
        if (!event.status().equals("DRAFT") && !event.status().equals("OFFER_SELECTED"))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CATERING_NOT_OPEN_FOR_OFFERS: the event is " + event.status());
        var vendor = db.query("select name from vendor.vendors where tenant_id=? and id=?",
                (rs, n) -> rs.getString(1), tenant, r.vendorId()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Vendor not found"));
        BigDecimal total = r.perPerson().multiply(BigDecimal.valueOf(event.headcount()));
        db.update("insert into catering.offers(id,tenant_id,event_id,vendor_id,vendor_name,per_person,total,menu_summary) values(?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), tenant, id, r.vendorId(), vendor, r.perPerson(), total, r.menuSummary());
        return one(id);
    }

    @PostMapping("/events/{id}/offers/{offerId}/select")
    @PreAuthorize(COORD)
    @Transactional
    EventView select(@PathVariable UUID id, @PathVariable UUID offerId) {
        UUID tenant = TenantContext.require();
        EventView event = one(id);
        if (!event.status().equals("DRAFT") && !event.status().equals("OFFER_SELECTED"))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CATERING_NOT_OPEN_FOR_SELECTION: the event is " + event.status());
        int found = db.update("update catering.offers set selected = (id = ?) where tenant_id=? and event_id=?", offerId, tenant, id);
        if (found == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found");
        db.update("update catering.events set selected_offer_id=?, status='OFFER_SELECTED', updated_at=now() where tenant_id=? and id=?", offerId, tenant, id);
        return one(id);
    }

    /** The company approves the chosen offer. Nothing is approved that nobody priced. */
    @PostMapping("/events/{id}/approve")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @Transactional
    EventView approve(@PathVariable UUID id) {
        UUID tenant = TenantContext.require();
        EventView event = one(id);
        if (event.offerId() == null || !event.status().equals("OFFER_SELECTED"))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CATERING_NO_SELECTED_OFFER: choose an offer before approving");
        db.update("update catering.events set status='APPROVED', approved_by=?, approved_at=now(), updated_at=now() where tenant_id=? and id=?",
                actor(), tenant, id);
        return one(id);
    }

    /** The food arrives and the invoice is booked in the company's name. Nothing is received before it is approved. */
    @PostMapping("/events/{id}/receive")
    @PreAuthorize(RECEIVER)
    @Transactional
    EventView receive(@PathVariable UUID id) {
        UUID tenant = TenantContext.require();
        EventView event = one(id);
        if (!event.status().equals("APPROVED"))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CATERING_NOT_APPROVED: the event is " + event.status());
        if (event.receivedAt() != null) return event;   // already received: pressing again changes nothing
        String invoice = "CAT-" + LocalDate.now().getYear() + "-" + id.toString().substring(0, 6).toUpperCase();
        db.update("update catering.events set status='RECEIVED', received_at=now(), invoice_number=?, updated_at=now() where tenant_id=? and id=?",
                invoice, tenant, id);
        return one(id);
    }

    @PostMapping("/events/{id}/cancel")
    @PreAuthorize(COORD)
    EventView cancel(@PathVariable UUID id) {
        UUID tenant = TenantContext.require();
        EventView event = one(id);
        if (event.status().equals("RECEIVED"))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CATERING_ALREADY_RECEIVED: a received event cannot be cancelled");
        db.update("update catering.events set status='CANCELLED', updated_at=now() where tenant_id=? and id=?", tenant, id);
        return one(id);
    }

    private EventView one(UUID id) {
        UUID tenant = TenantContext.require();
        return db.query("""
                select e.id, e.title, e.event_date, e.headcount, e.per_person_budget, e.status, e.selected_offer_id,
                       e.invoice_number, e.approved_at, e.received_at,
                       (select a.full_name from company.employees a where a.user_id = e.approved_by) as approved_by_name
                  from catering.events e where e.tenant_id=? and e.id=?
                """, (rs, n) -> {
                    UUID eventId = rs.getObject(1, UUID.class);
                    UUID offerId = rs.getObject(7, UUID.class);
                    List<OfferView> offers = db.query("""
                            select id, vendor_id, vendor_name, per_person, total, menu_summary, selected
                              from catering.offers where tenant_id=? and event_id=? order by created_at
                            """, (r2, n2) -> new OfferView(r2.getObject(1, UUID.class), r2.getObject(2, UUID.class), r2.getString(3),
                            money(r2.getBigDecimal(4)), money(r2.getBigDecimal(5)), r2.getString(6), r2.getBoolean(7)), tenant, eventId);
                    OfferView chosen = offers.stream().filter(OfferView::selected).findFirst().orElse(null);
                    return new EventView(eventId, rs.getString(2), rs.getObject(3, LocalDate.class), rs.getInt(4),
                            money(rs.getBigDecimal(5)), rs.getString(6), chosen == null ? null : chosen.vendorName(), offerId,
                            chosen == null ? null : chosen.total(), rs.getString(8), rs.getString(11),
                            rs.getObject(9, OffsetDateTime.class), rs.getObject(10, OffsetDateTime.class), offers);
                }, tenant, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Catering event not found"));
    }

    private static MoneyDto money(BigDecimal amount) {
        return amount == null ? null : MoneyDto.of(Money.of(amount, Money.EGP));
    }

    private UUID actor() {
        return UUID.fromString(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getName());
    }
}
