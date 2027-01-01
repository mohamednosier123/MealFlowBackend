package com.app.catering;

import com.app.shared.DomainException;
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
                       @NotNull @DecimalMin("0.00") @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal perPersonBudget) {}

    record CreateOffer(@NotNull UUID vendorId, @NotNull @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal perPerson,
                       @Size(max = 1000) String menuSummary) {}

    private final JdbcTemplate db;
    private final com.app.ledger.LedgerApi ledger;
    /** Zero until the company agrees a catering commission; a setting, not a constant, so it can change without a build. */
    private final java.math.BigDecimal commissionRate;

    CateringController(JdbcTemplate db, com.app.ledger.LedgerApi ledger,
                       @org.springframework.beans.factory.annotation.Value("${app.catering.commission-rate:0}") java.math.BigDecimal commissionRate) {
        this.db = db;
        this.ledger = ledger;
        this.commissionRate = commissionRate;
    }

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
        // An event that already happened cannot be catered: the date is checked before anything is written.
        if (r.date().isBefore(LocalDate.now(java.time.ZoneId.of("Africa/Cairo"))))
            throw new DomainException("EVENT_DATE_IN_PAST: " + r.date() + " has already passed; pick a coming day");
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
        // A price per person is a price: zero is not an offer, and neither is three decimal places.
        BigDecimal perPerson = com.app.shared.Money.typed(r.perPerson(), "the price per person");
        if (perPerson.signum() <= 0) throw new DomainException("OFFER_PRICE_INVALID: the price per person must be more than zero");
        var vendor = db.query("select name from vendor.vendors where tenant_id=? and id=?",
                (rs, n) -> rs.getString(1), tenant, r.vendorId()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Vendor not found"));
        BigDecimal total = perPerson.multiply(BigDecimal.valueOf(event.headcount()));
        db.update("insert into catering.offers(id,tenant_id,event_id,vendor_id,vendor_name,per_person,total,menu_summary) values(?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), tenant, id, r.vendorId(), vendor, perPerson, total, r.menuSummary());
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
        // What the event is comes first: a cancelled event answered "choose an offer", which is advice about an event
        // that is not happening.
        if (java.util.Set.of("CANCELLED", "RECEIVED").contains(event.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CATERING_EVENT_CLOSED: the event is " + event.status());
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
        // Food cannot arrive before the day it is cooked for. Receiving early booked the invoice and closed the event
        // while the kitchen had not started, and nothing could put it back.
        if (event.date() != null && event.date().isAfter(LocalDate.now(java.time.ZoneId.of("Africa/Cairo"))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CATERING_TOO_EARLY: the event is on " + event.date());
        String invoice = "CAT-" + LocalDate.now().getYear() + "-" + id.toString().substring(0, 6).toUpperCase();
        db.update("update catering.events set status='RECEIVED', received_at=now(), invoice_number=?, updated_at=now() where tenant_id=? and id=?",
                invoice, tenant, id);
        bill(tenant, one(id));
        return one(id);
    }

    @PostMapping("/events/{id}/cancel")
    @PreAuthorize(COORD)
    EventView cancel(@PathVariable UUID id) {
        UUID tenant = TenantContext.require();
        EventView event = one(id);
        if (event.status().equals("RECEIVED")) {
            // The food arrived and the bill exists: cancelling the event takes the bill back, unless it was already paid.
            // Money that has left the company is not undone here; finance settles that by hand.
            Integer paid = db.queryForObject("select count(*) from vendor_settlements s join vendor_settlement_orders o on o.settlement_id=s.id "
                    + "where s.tenant_id=? and o.source_type='CATERING' and o.source_id=? and s.status='PAID'", Integer.class, tenant, id);
            if (paid != null && paid > 0)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "CATERING_ALREADY_PAID: the bill for this event was paid; finance has to correct it");
            db.update("update vendor_settlements s set status='VOID', void_reason=?, voided_by=?, voided_at=now() "
                    + "where s.tenant_id=? and s.status in ('DRAFT','APPROVED') and exists "
                    + "(select 1 from vendor_settlement_orders o where o.settlement_id=s.id and o.source_type='CATERING' and o.source_id=?)",
                    "The catering event was cancelled after it was received", actor(), tenant, id);
        }
        db.update("update catering.events set status='CANCELLED', updated_at=now() where tenant_id=? and id=?", tenant, id);
        return one(id);
    }

    /**
     * A received event becomes a bill: one settlement row for the restaurant, with no commission, and one ledger posting
     * that makes it the company's cost and its debt to that restaurant until finance pays it. Pressing receive twice
     * changes nothing - the settlement line is unique per event, and the ledger key is the event's.
     */
    private void bill(UUID tenant, EventView received) {
        if (received.offerTotal() == null || received.offerTotal().amount() == null
                || new java.math.BigDecimal(received.offerTotal().amount()).signum() <= 0) return;
        java.util.List<Object[]> vendor = db.query("select vendor_id, vendor_name, total from catering.offers where tenant_id=? and event_id=? and selected",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getString(2), rs.getBigDecimal(3)}, tenant, received.id());
        if (vendor.isEmpty()) return;
        UUID vendorId = (UUID) vendor.get(0)[0];
        String vendorName = (String) vendor.get(0)[1];
        java.math.BigDecimal gross = ((java.math.BigDecimal) vendor.get(0)[2]).setScale(2, java.math.RoundingMode.HALF_EVEN);
        java.math.BigDecimal commission = gross.multiply(commissionRate).setScale(2, java.math.RoundingMode.HALF_EVEN);
        java.math.BigDecimal net = gross.subtract(commission);
        UUID settlementId = UUID.randomUUID();
        int created = db.update("""
                insert into vendor_settlements(id, tenant_id, vendor_id, vendor_name, period_start, period_end, gross_amount,
                       commission_rate, commission_amount, net_amount, order_count, status, created_by, kind)
                select ?,?,?,?,?,?,?,?,?,?,1,'DRAFT',?,'CATERING'
                 where not exists (select 1 from vendor_settlement_orders o where o.source_type='CATERING' and o.source_id=?)
                """, settlementId, tenant, vendorId, vendorName, received.date(), received.date(), gross,
                commissionRate, commission, net, actor(), received.id());
        if (created == 0) return;                 // this event already has its bill
        db.update("insert into vendor_settlement_orders(settlement_id, source_type, source_id, amount) values (?,?,?,?)",
                settlementId, "CATERING", received.id(), gross);
        ledger.postCateringExpense(tenant, received.id(), com.app.shared.Money.of(gross, com.app.shared.Money.EGP), actor(),
                "catering-expense:" + received.id());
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
