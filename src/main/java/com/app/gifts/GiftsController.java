package com.app.gifts;

import com.app.payment.VendorSettlementApi;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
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
 * Gifts and occasions. One campaign is one occasion: an item, how many each person gets, the delivery date and who receives it. One
 * supplier quotes a price and a delivery date, the administrator approves that exact quotation (which is also the moment the company
 * is committed to the cost), the office boy receives the goods and records who got what, and the platform's margin comes off the
 * supplier side through the existing vendor settlement.
 */
@RestController
@RequestMapping("/api/v1/gifts")
class GiftsController {

    record CreateCampaign(@NotNull String occasion, @Size(max = 120) String occasionLabel, @NotBlank @Size(max = 160) String itemName,
                          @Size(max = 800) String itemDescription, @Size(max = 500) String imageUrl, @Min(1) @Max(100) Integer quantityPerRecipient,
                          @NotNull LocalDate deliveryDate, @NotNull String recipientScope, UUID departmentId, List<UUID> recipientIds,
                          @Min(0) @Max(120) Integer reminderLeadDays, @Size(max = 120) String idempotencyKey) {}

    /** supplierVendorId is optional: the supplier sending the price is the caller, so the server takes it from his own vendor. */
    record QuoteRequest(UUID supplierVendorId, @NotNull @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal unitPrice, @NotNull LocalDate promisedDate, @Size(max = 300) String note) {}

    record ApproveRequest(@DecimalMin("0") @DecimalMax("0.5") BigDecimal marginRate) {}

    record HandoutRequest(@NotNull UUID employeeId, @Min(1) @Max(100) Integer quantity, @Size(max = 300) String note) {}

    record ReasonRequest(@Size(max = 300) String reason) {}

    record QuoteView(UUID id, int version, UUID supplierVendorId, String supplierName, BigDecimal unitPrice, BigDecimal total, LocalDate promisedDate,
                     String note, String status, OffsetDateTime proposedAt, OffsetDateTime decidedAt) {}

    record EventView(String from, String to, String note, OffsetDateTime at) {}

    /**
     * What the company sees. It carries the price the company pays and nothing about how the platform makes its money: the margin
     * lives on the supplier side and is reported on the platform's own endpoint.
     */
    record CampaignView(UUID id, String occasion, String occasionLabel, String itemName, String itemDescription, String imageUrl, int quantityPerRecipient,
                        int recipientCount, int totalQuantity, LocalDate deliveryDate, String recipientScope, UUID departmentId, String departmentName,
                        String status, UUID supplierVendorId, String supplierName, BigDecimal approvedTotal, UUID settlementId, int handedOut, int remaining,
                        OffsetDateTime reminderDueAt, OffsetDateTime reminderSentAt, OffsetDateTime createdAt, OffsetDateTime approvedAt,
                        OffsetDateTime receivedAt, OffsetDateTime completedAt, List<QuoteView> quotes, List<EventView> events) {}

    /** The platform's own view of what it earns on the supplier side. Super administrators only. */
    record PlatformMargin(UUID campaignId, String occasion, String occasionLabel, String itemName, String supplierName, String status, BigDecimal approvedTotal,
                          BigDecimal marginRate, BigDecimal marginAmount, BigDecimal supplierNet, UUID settlementId, OffsetDateTime approvedAt) {}

    record PlatformMarginReport(UUID tenantId, LocalDate from, LocalDate to, int campaigns, BigDecimal totalCompanyPays, BigDecimal totalMargin,
                                BigDecimal totalSupplierNet, List<PlatformMargin> rows) {}

    record RecipientView(UUID employeeId, String employeeName, String department, int quantity, boolean handedOut, OffsetDateTime handedOutAt, String note) {}

    record SupplierView(UUID id, String name) {}

    record MyGift(UUID campaignId, String occasion, String occasionLabel, String itemName, String itemDescription, String imageUrl, int quantity,
                  LocalDate deliveryDate, String status, boolean handedOut, OffsetDateTime handedOutAt) {}

    private static final String SELECT = "select c.id,c.occasion,c.occasion_label,c.item_name,c.item_description,c.image_url,c.quantity_per_recipient,c.delivery_date,"
            + "c.recipient_scope,c.department_id,d.name,c.recipient_count,c.status,c.approved_total,c.margin_rate,c.margin_amount,c.supplier_net,c.settlement_id,"
            + "c.reminder_due_at,c.reminder_sent_at,c.created_at,c.approved_at,c.received_at,c.completed_at,"
            + "(select count(*) from gifts.campaign_recipients r where r.campaign_id=c.id and r.handed_out_at is not null) "
            + "from gifts.campaigns c left join company.departments d on d.id=c.department_id ";

    private final GiftsSupport s;
    private final JdbcTemplate db;
    private final VendorApi vendors;
    private final VendorSettlementApi settlements;

    GiftsController(GiftsSupport s, JdbcTemplate db, VendorApi vendors, VendorSettlementApi settlements) {
        this.s = s;
        this.db = db;
        this.vendors = vendors;
        this.settlements = settlements;
    }

    // ---- the administrator raises the campaign

    @PostMapping("/campaigns")
    @Transactional
    ResponseEntity<CampaignView> create(@Valid @RequestBody CreateCampaign r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.manage(jwt, auth);
        String occasion = r.occasion().trim().toUpperCase();
        if (!GiftRules.OCCASIONS.contains(occasion)) throw new DomainException("OCCASION_INVALID: use RAMADAN, EID, SHAM_EL_NESSIM, BIRTHDAY or OTHER");
        if (occasion.equals("OTHER") && (r.occasionLabel() == null || r.occasionLabel().isBlank())) throw new DomainException("OCCASION_LABEL_REQUIRED: name the occasion");
        String scope = r.recipientScope().trim().toUpperCase();
        if (!GiftRules.SCOPES.contains(scope)) throw new DomainException("RECIPIENT_SCOPE_INVALID: use ALL, DEPARTMENT or LIST");
        if (r.deliveryDate().isBefore(LocalDate.now(s.zone()))) throw new DomainException("DELIVERY_DATE_IN_PAST: choose the day the gifts are handed out");
        int perRecipient = r.quantityPerRecipient() == null ? 1 : r.quantityPerRecipient();
        int leadDays = r.reminderLeadDays() == null ? 7 : r.reminderLeadDays();
        List<UUID> people = s.recipients(c.tenant(), scope, r.departmentId(), r.recipientIds());
        String key = r.idempotencyKey() == null || r.idempotencyKey().isBlank() ? null : r.idempotencyKey().trim();

        UUID id = UUID.randomUUID();
        List<UUID> inserted = db.query("insert into gifts.campaigns(id,tenant_id,occasion,occasion_label,item_name,item_description,image_url,quantity_per_recipient,delivery_date,"
                        + "recipient_scope,department_id,recipient_count,status,reminder_lead_days,reminder_due_at,created_by,idempotency_key) "
                        + "values (?,?,?,?,?,?,?,?,?,?,?,?,'DRAFT',?,?,?,?) on conflict (tenant_id,idempotency_key) do nothing returning id",
                (rs, n) -> (UUID) rs.getObject(1), id, c.tenant(), occasion, r.occasionLabel(), r.itemName().trim(), r.itemDescription(), r.imageUrl(), perRecipient,
                r.deliveryDate(), scope, r.departmentId(), people.size(), leadDays, GiftRules.reminderDue(r.deliveryDate(), leadDays, s.zone()), c.userId(), key);
        if (inserted.isEmpty()) {
            UUID first = db.queryForObject("select id from gifts.campaigns where tenant_id=? and idempotency_key=?", UUID.class, c.tenant(), key);
            return ResponseEntity.ok(load(c.tenant(), first));
        }
        for (UUID employee : people) {
            db.update("insert into gifts.campaign_recipients(campaign_id,tenant_id,employee_id,quantity) values (?,?,?,?)", id, c.tenant(), employee, perRecipient);
        }
        event(c, id, null, "DRAFT", null);
        s.audit(c, "GIFT_CAMPAIGN_CREATED", id, "{\"occasion\":\"" + occasion + "\",\"recipients\":" + people.size() + "}");
        s.notify(c.tenant(), s.officeBoys(c.tenant()), "A gift campaign needs a quote", "في حملة هدايا محتاجة عرض سعر",
                r.itemName().trim() + " x " + GiftRules.totalQuantity(people.size(), perRecipient) + " for " + r.deliveryDate(),
                r.itemName().trim() + " × " + GiftRules.totalQuantity(people.size(), perRecipient) + " يوم " + r.deliveryDate(), "GIFT_CAMPAIGN", id);
        return ResponseEntity.status(HttpStatus.CREATED).body(load(c.tenant(), id));
    }

    @GetMapping("/campaigns")
    List<CampaignView> list(@RequestParam(required = false) String status, @RequestParam(defaultValue = "100") int limit,
                            @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        int max = Math.min(Math.max(limit, 1), 300);
        String f = status == null || status.isBlank() ? null : status.trim().toUpperCase();
        // A gift shop is not office staff: he sees the campaigns he is invited to price - the ones still open, and the
        // ones he has already priced - and nothing else of the company's.
        if (!c.admin() && !c.provider() && !c.coordinator()) {
            java.util.List<UUID> mine = s.myVendorsOfType(c, com.app.vendor.VendorType.GIFT_SHOP);
            if (mine.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "OFFICE_STAFF_ONLY");
            return attach(c.tenant(), db.query(SELECT + "where c.tenant_id=? and (c.status in ('DRAFT','QUOTED') "
                            + "or exists (select 1 from gifts.quotes q where q.campaign_id=c.id and q.supplier_vendor_id=?)) "
                            + "and (?::text is null or c.status=?) order by c.delivery_date desc, c.created_at desc limit ?",
                    this::header, c.tenant(), mine.get(0), f, f, max));
        }
        return attach(c.tenant(), db.query(SELECT + "where c.tenant_id=? and (?::text is null or c.status=?) order by c.delivery_date desc, c.created_at desc limit ?",
                this::header, c.tenant(), f, f, max));
    }

    @GetMapping("/campaigns/{id}")
    CampaignView one(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        CampaignView v = load(c.tenant(), id);
        if (!c.admin() && !c.provider()) {
            Integer mine = db.queryForObject("select count(*) from gifts.campaign_recipients where campaign_id=? and employee_id=?", Integer.class, id, c.employeeId());
            if (mine == null || mine == 0) {
                // The invited gift shop reads the campaign it has to price, and the ones still open for a price.
                java.util.List<UUID> shops = s.myVendorsOfType(c, com.app.vendor.VendorType.GIFT_SHOP);
                Integer priced = shops.isEmpty() ? 0 : db.queryForObject(
                        "select count(*) from gifts.quotes where campaign_id=? and supplier_vendor_id=?", Integer.class, id, shops.get(0));
                boolean open = "DRAFT".equals(v.status());
                if ((priced == null || priced == 0) && !open) throw new NotFoundException("Campaign not found");
            }
        }
        return v;
    }

    @PostMapping("/campaigns/{id}/cancel")
    @Transactional
    CampaignView cancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest body, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.manage(jwt, auth);
        var locked = lock(c.tenant(), id);
        String reason = body == null || body.reason() == null || body.reason().isBlank() ? "Cancelled by the administrator" : body.reason().trim();
        if (!GiftRules.campaignMove(locked.status(), "CANCELLED", GiftRules.Actor.ADMIN)) throw new ConflictException("INVALID_TRANSITION: " + locked.status() + " -> CANCELLED");
        // once the supplier has been paid, cancelling here would take the company's bill away while the money is already out:
        // that has to be a decision finance makes, not a button on the campaign
        if (locked.settlementId() != null) {
            String paid = db.query("select status from vendor_settlements where tenant_id=? and id=?",
                    (rs, n) -> rs.getString(1), c.tenant(), locked.settlementId()).stream().findFirst().orElse(null);
            if ("PAID".equals(paid)) throw new ConflictException("SETTLEMENT_PAID: the supplier was already paid for this campaign, so finance has to reverse it");
        }
        db.update("update gifts.campaigns set status='CANCELLED',cancel_reason=?,cancelled_at=now(),updated_at=now() where tenant_id=? and id=?", reason, c.tenant(), id);
        db.update("update gifts.quotes set status='SUPERSEDED',decided_at=now() where campaign_id=? and status='PROPOSED'", id);
        event(c, id, locked.status(), "CANCELLED", reason);
        // the company was never meant to pay for this: the draft settlement goes with it, freeing the supplier
        if (locked.settlementId() != null) settlements.voidSupplierPayout(c.tenant(), locked.settlementId(), "Gift campaign cancelled", c.userId());
        s.audit(c, "GIFT_CAMPAIGN_CANCELLED", id, "{\"reason\":\"" + reason.replace("\"", "'") + "\"}");
        s.notify(c.tenant(), s.officeBoys(c.tenant()), "Gift campaign cancelled", "حملة الهدايا اتلغت", reason, reason, "GIFT_CAMPAIGN", id);
        return load(c.tenant(), id);
    }

    // ---- one supplier quotes

    /** The gift suppliers of the company: a separate kind of supplier from the restaurants employees order from. */
    @GetMapping("/suppliers")
    List<SupplierView> suppliers(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        return vendors.listVendors(c.tenant()).stream().filter(VendorView::active).filter(v -> v.type() == VendorType.GIFT_SHOP)
                .map(v -> new SupplierView(v.id(), v.name())).toList();
    }

    /**
     * The supplier sends his own price and promised date for the campaign. Nobody on the company side types it: the
     * coordinator only invites and later chooses, the administrator only approves. The total is computed here from the
     * unit price, never sent by the client.
     */
    @PostMapping("/campaigns/{id}/quotes")
    @Transactional
    CampaignView quote(@PathVariable UUID id, @Valid @RequestBody QuoteRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        java.util.List<UUID> mySuppliers = s.myVendorsOfType(c, com.app.vendor.VendorType.GIFT_SHOP);
        if (mySuppliers.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "Only the supplier himself sends his price");
        var locked = lock(c.tenant(), id);
        if (!GiftRules.campaignMove(locked.status(), "QUOTED", c.actor())) throw new ConflictException("INVALID_TRANSITION: " + locked.status() + " -> QUOTED");
        if (r.promisedDate().isAfter(locked.deliveryDate())) throw new DomainException("PROMISED_DATE_TOO_LATE: the supplier must deliver on or before " + locked.deliveryDate());
        UUID supplierId = r.supplierVendorId() != null && mySuppliers.contains(r.supplierVendorId()) ? r.supplierVendorId() : mySuppliers.get(0);
        VendorView supplier = vendors.findVendor(c.tenant(), supplierId)
                .orElseThrow(() -> new DomainException("SUPPLIER_INVALID: this supplier is not yours"));
        if (supplier.type() != VendorType.GIFT_SHOP) throw new DomainException("SUPPLIER_NOT_A_GIFT_SHOP: add this supplier as a gift shop first");
        int units = GiftRules.totalQuantity(locked.recipientCount(), locked.quantityPerRecipient());
        // The typed price is checked before it is rounded: three decimals are refused for being three decimals, and a
        // price that is really zero is refused for being zero, so the message always names the real problem.
        BigDecimal unitPrice = com.app.shared.Money.typed(r.unitPrice(), "the price per unit");
        BigDecimal total = GiftRules.quoteTotal(unitPrice, units);
        if (total.signum() <= 0) throw new DomainException("PRICE_INVALID: the quote must cost more than zero");

        // each supplier keeps his own offer: several suppliers may price the same campaign, side by side
        db.update("update gifts.quotes set status='SUPERSEDED',decided_at=now() where campaign_id=? and supplier_vendor_id=? and status='PROPOSED'", id, supplier.id());
        int version = db.queryForObject("select coalesce(max(version),0)+1 from gifts.quotes where campaign_id=?", Integer.class, id);
        UUID quoteId = UUID.randomUUID();
        db.update("insert into gifts.quotes(id,tenant_id,campaign_id,version,supplier_vendor_id,supplier_name,unit_price,total,promised_date,note,status,proposed_by) "
                        + "values (?,?,?,?,?,?,?,?,?,?,'PROPOSED',?)",
                quoteId, c.tenant(), id, version, supplier.id(), supplier.name(), unitPrice, total, r.promisedDate(), r.note(), c.userId());
        db.update("update gifts.campaigns set status='QUOTED',supplier_vendor_id=?,updated_at=now() where tenant_id=? and id=?", supplier.id(), c.tenant(), id);
        event(c, id, locked.status(), "QUOTED", null);
        s.audit(c, "GIFT_QUOTE_PROPOSED", id, "{\"supplier\":\"" + supplier.name().replace("\"", "'") + "\",\"total\":\"" + total.toPlainString() + "\",\"version\":" + version + "}");
        s.notify(c.tenant(), s.administrators(c.tenant()), "A gift quote is waiting for your approval", "عرض سعر هدايا محتاج موافقتك",
                supplier.name() + ": " + total.toPlainString() + " EGP", supplier.name() + ": " + total.toPlainString() + " جنيه", "GIFT_CAMPAIGN", id);
        return load(c.tenant(), id);
    }

    /** The coordinator compares the suppliers' offers and picks one; the administrator then approves that price. */
    @PostMapping("/campaigns/{id}/quotes/{quoteId}/select")
    @Transactional
    CampaignView select(@PathVariable UUID id, @PathVariable UUID quoteId, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.manage(jwt, auth);
        var locked = lock(c.tenant(), id);
        if (!GiftRules.campaignMove(locked.status(), "QUOTED", c.actor())) throw new ConflictException("INVALID_TRANSITION: " + locked.status() + " -> QUOTED");
        int n = db.update("update gifts.quotes set status='SELECTED',decided_by=?,decided_at=now() where campaign_id=? and id=? and status='PROPOSED'",
                c.userId(), id, quoteId);
        if (n == 0) throw new ConflictException("QUOTATION_NOT_OPEN: that offer is not waiting for a decision");
        db.update("update gifts.quotes set status='NOT_CHOSEN' where campaign_id=? and id<>? and status='PROPOSED'", id, quoteId);
        s.audit(c, "GIFT_QUOTE_SELECTED", id, "{\"quote\":\"" + quoteId + "\"}");
        return load(c.tenant(), id);
    }

    /**
     * The administrator approves ONE quotation. This is the only way a campaign becomes committed: the company owes the quoted total,
     * the platform's margin is recorded on the supplier side, and a draft settlement is created for the finance team to pay.
     */
    @PostMapping("/campaigns/{id}/quotes/{quoteId}/approve")
    @Transactional
    CampaignView approve(@PathVariable UUID id, @PathVariable UUID quoteId, @RequestBody(required = false) @Valid ApproveRequest body,
                         @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        var locked = lock(c.tenant(), id);
        if (!GiftRules.campaignMove(locked.status(), "APPROVED", GiftRules.Actor.ADMIN)) throw new ConflictException("INVALID_TRANSITION: " + locked.status() + " -> APPROVED");
        var quote = db.query("select id,version,supplier_vendor_id,supplier_name,total,promised_date,status from gifts.quotes where campaign_id=? and status in ('SELECTED','PROPOSED') order by case when status='SELECTED' then 0 else 1 end, version desc limit 1",
                        (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getInt(2), rs.getObject(3, UUID.class), rs.getString(4), rs.getBigDecimal(5), rs.getObject(6, LocalDate.class), rs.getString(7)}, id)
                .stream().findFirst().orElseThrow(() -> new ConflictException("NO_QUOTATION: there is no quote to approve yet"));
        if (!quote[0].equals(quoteId) || !"SELECTED".equals(quote[6]))
            throw new ConflictException("QUOTE_NOT_SELECTED: the coordinator has to choose the offer first");
        BigDecimal total = GiftRules.money((BigDecimal) quote[4]);
        BigDecimal rate = s.marginRate(c, body == null ? null : body.marginRate());
        BigDecimal margin = GiftRules.margin(total, rate);
        BigDecimal net = total.subtract(margin);
        UUID supplierId = (UUID) quote[2];
        String supplierName = (String) quote[3];

        UUID settlementId = settlements.recordSupplierPayout(c.tenant(), supplierId, supplierName, (LocalDate) quote[5], total, rate, "GIFT", id, c.userId());
        db.update("update gifts.quotes set status='APPROVED',decided_by=?,decided_at=now() where id=?", c.userId(), quoteId);
        db.update("update gifts.campaigns set status='APPROVED',approved_quote_id=?,approved_total=?,margin_rate=?,margin_amount=?,supplier_net=?,settlement_id=?,approved_at=now(),updated_at=now() "
                + "where tenant_id=? and id=?", quoteId, total, rate, margin, net, settlementId, c.tenant(), id);
        event(c, id, locked.status(), "APPROVED", null);
        s.audit(c, "GIFT_CAMPAIGN_APPROVED", id, "{\"total\":\"" + total.toPlainString() + "\",\"margin\":\"" + margin.toPlainString() + "\"}");
        s.notify(c.tenant(), s.officeBoys(c.tenant()), "Gift campaign approved - please order it", "حملة الهدايا اتوافقت عليها - اطلبها",
                supplierName + ": " + total.toPlainString() + " EGP, deliver by " + quote[5], supplierName + ": " + total.toPlainString() + " جنيه، التسليم " + quote[5], "GIFT_CAMPAIGN", id);
        return load(c.tenant(), id);
    }

    @PostMapping("/campaigns/{id}/quotes/{quoteId}/decline")
    @Transactional
    CampaignView decline(@PathVariable UUID id, @PathVariable UUID quoteId, @RequestBody(required = false) ReasonRequest body,
                         @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.manage(jwt, auth);
        var locked = lock(c.tenant(), id);
        if (!GiftRules.campaignMove(locked.status(), "DRAFT", GiftRules.Actor.ADMIN)) throw new ConflictException("INVALID_TRANSITION: " + locked.status() + " -> DRAFT");
        int n = db.update("update gifts.quotes set status='DECLINED',decided_by=?,decided_at=now() where id=? and campaign_id=? and status='PROPOSED'", c.userId(), quoteId, id);
        if (n == 0) throw new ConflictException("QUOTATION_OUTDATED: that quote is not open any more");
        String reason = body == null || body.reason() == null ? null : body.reason().trim();
        db.update("update gifts.campaigns set status='DRAFT',updated_at=now() where tenant_id=? and id=?", c.tenant(), id);
        event(c, id, locked.status(), "DRAFT", reason);
        s.audit(c, "GIFT_QUOTE_DECLINED", id, "{}");
        s.notify(c.tenant(), s.officeBoys(c.tenant()), "The quote was declined", "عرض السعر اترفض", reason == null ? "" : reason, reason == null ? "" : reason, "GIFT_CAMPAIGN", id);
        return load(c.tenant(), id);
    }

    // ---- the office boy receives and hands out

    @PostMapping("/campaigns/{id}/receive")
    @Transactional
    CampaignView receive(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var locked = lock(c.tenant(), id);
        if (!GiftRules.campaignMove(locked.status(), "RECEIVED", c.actor())) throw new ConflictException("INVALID_TRANSITION: " + locked.status() + " -> RECEIVED");
        db.update("update gifts.campaigns set status='RECEIVED',received_at=now(),updated_at=now() where tenant_id=? and id=?", c.tenant(), id);
        event(c, id, locked.status(), "RECEIVED", null);
        s.audit(c, "GIFT_CAMPAIGN_RECEIVED", id, "{}");
        s.notify(c.tenant(), s.administrators(c.tenant()), "The gifts arrived", "الهدايا وصلت", locked.itemName(), locked.itemName(), "GIFT_CAMPAIGN", id);
        return load(c.tenant(), id);
    }

    /** Records that one person actually received their gift. The last hand-over completes the campaign. */
    @PostMapping("/campaigns/{id}/handouts")
    @Transactional
    CampaignView handOut(@PathVariable UUID id, @Valid @RequestBody HandoutRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var locked = lock(c.tenant(), id);
        if (!locked.status().equals("RECEIVED") && !locked.status().equals("COMPLETED")) throw new ConflictException("NOT_RECEIVED: record the delivery before handing gifts out");
        var row = db.query("select quantity,handed_out_at from gifts.campaign_recipients where campaign_id=? and employee_id=?",
                (rs, n) -> new Object[]{rs.getInt(1), rs.getObject(2, OffsetDateTime.class)}, id, r.employeeId()).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("This person is not on the campaign"));
        if (row[1] != null) throw new ConflictException("ALREADY_HANDED_OUT: this person already received the gift");
        int entitled = (Integer) row[0];
        int quantity = r.quantity() == null ? entitled : r.quantity();
        if (quantity > entitled) throw new DomainException("QUANTITY_TOO_HIGH: this person is entitled to " + entitled);
        db.update("update gifts.campaign_recipients set handed_out_at=now(),handed_out_by=?,quantity=?,note=? where campaign_id=? and employee_id=?",
                c.userId(), quantity, r.note(), id, r.employeeId());
        s.audit(c, "GIFT_HANDED_OUT", id, "{\"employee\":\"" + r.employeeId() + "\",\"quantity\":" + quantity + "}");
        Integer left = db.queryForObject("select count(*) from gifts.campaign_recipients where campaign_id=? and handed_out_at is null", Integer.class, id);
        if (left != null && left == 0 && GiftRules.campaignMove("RECEIVED", "COMPLETED", GiftRules.Actor.PROVIDER)) {
            db.update("update gifts.campaigns set status='COMPLETED',completed_at=now(),updated_at=now() where tenant_id=? and id=?", c.tenant(), id);
            event(c, id, "RECEIVED", "COMPLETED", null);
            s.notify(c.tenant(), s.administrators(c.tenant()), "Every gift was handed out", "كل الهدايا اتسلمت", locked.itemName(), locked.itemName(), "GIFT_CAMPAIGN", id);
        }
        return load(c.tenant(), id);
    }

    /** Undoes a hand-over recorded against the wrong person; the campaign goes back to RECEIVED until it is complete again. */
    @PostMapping("/campaigns/{id}/handouts/{employeeId}/undo")
    @Transactional
    CampaignView undoHandOut(@PathVariable UUID id, @PathVariable UUID employeeId, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        var locked = lock(c.tenant(), id);
        if (!locked.status().equals("RECEIVED") && !locked.status().equals("COMPLETED")) throw new ConflictException("INVALID_TRANSITION: " + locked.status());
        int n = db.update("update gifts.campaign_recipients set handed_out_at=null,handed_out_by=null,note=null where campaign_id=? and employee_id=? and handed_out_at is not null", id, employeeId);
        if (n == 0) throw new NotFoundException("There is no hand-over recorded for this person");
        if (locked.status().equals("COMPLETED")) {
            db.update("update gifts.campaigns set status='RECEIVED',completed_at=null,updated_at=now() where tenant_id=? and id=?", c.tenant(), id);
            event(c, id, "COMPLETED", "RECEIVED", null);
        }
        s.audit(c, "GIFT_HANDOUT_UNDONE", id, "{\"employee\":\"" + employeeId + "\"}");
        return load(c.tenant(), id);
    }

    @GetMapping("/campaigns/{id}/recipients")
    List<RecipientView> recipients(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        load(c.tenant(), id);                       // 404 when the campaign is another company's
        return db.query("select r.employee_id,e.full_name,dep.name,r.quantity,r.handed_out_at,r.note from gifts.campaign_recipients r "
                        + "join company.employees e on e.id=r.employee_id left join company.departments dep on dep.id=e.department_id "
                        + "where r.campaign_id=? order by r.handed_out_at nulls first, e.full_name",
                (rs, n) -> new RecipientView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getObject(5) != null,
                        rs.getObject(5, OffsetDateTime.class), rs.getString(6)), id);
    }

    /** What an employee sees: the gifts they are entitled to, and whether they have received theirs. */
    @GetMapping("/mine")
    List<MyGift> mine(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        return db.query("select c.id,c.occasion,c.occasion_label,c.item_name,c.item_description,c.image_url,r.quantity,c.delivery_date,c.status,r.handed_out_at "
                        + "from gifts.campaign_recipients r join gifts.campaigns c on c.id=r.campaign_id "
                        + "where r.tenant_id=? and r.employee_id=? and c.status in ('APPROVED','RECEIVED','COMPLETED') order by c.delivery_date desc limit 50",
                (rs, n) -> new MyGift((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7),
                        rs.getObject(8, LocalDate.class), rs.getString(9), rs.getObject(10) != null, rs.getObject(10, OffsetDateTime.class)), c.tenant(), c.employeeId());
    }

    /**
     * What the platform earns on the supplier side, per campaign. This is the only place the margin is reported, and only the platform
     * (a super administrator) may call it: the company sees the price it pays and nothing else.
     */
    @GetMapping("/platform/margins")
    PlatformMarginReport platformMargins(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                                         @RequestParam(required = false) UUID tenantId, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.platform(jwt, auth);
        // the platform operator runs on its own tenant, so the company being reported on is named explicitly
        UUID tenant = tenantId == null ? c.tenant() : tenantId;
        LocalDate end = to == null ? LocalDate.now(s.zone()) : to, start = from == null ? end.minusDays(89) : from;
        // the margin is earned when the company commits, so the window is the approval date, not the delivery date
        OffsetDateTime windowStart = start.atStartOfDay(s.zone()).toOffsetDateTime(), windowEnd = end.plusDays(1).atStartOfDay(s.zone()).toOffsetDateTime();
        // a campaign whose settlement was voided never earned the platform anything, so it is left out of the total
        List<PlatformMargin> rows = db.query("select c.id,c.occasion,c.occasion_label,c.item_name,"
                        + "(select q.supplier_name from gifts.quotes q where q.id=c.approved_quote_id),c.status,c.approved_total,c.margin_rate,c.margin_amount,c.supplier_net,"
                        + "c.settlement_id,c.approved_at from gifts.campaigns c left join vendor_settlements v on v.id=c.settlement_id "
                        + "where c.tenant_id=? and c.approved_at >= ? and c.approved_at < ? and coalesce(v.status,'') <> 'VOID' order by c.approved_at desc limit 500",
                (rs, n) -> new PlatformMargin((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        GiftRules.money(rs.getBigDecimal(7)), rs.getBigDecimal(8), GiftRules.money(rs.getBigDecimal(9)), GiftRules.money(rs.getBigDecimal(10)),
                        (UUID) rs.getObject(11), rs.getObject(12, OffsetDateTime.class)), tenant, windowStart, windowEnd);
        BigDecimal gross = rows.stream().map(PlatformMargin::approvedTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal margin = rows.stream().map(PlatformMargin::marginAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal net = rows.stream().map(PlatformMargin::supplierNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new PlatformMarginReport(tenant, start, end, rows.size(), GiftRules.money(gross), GiftRules.money(margin), GiftRules.money(net), rows);
    }

    // ---- internals

    record Locked(UUID id, String status, String itemName, LocalDate deliveryDate, int quantityPerRecipient, int recipientCount, UUID settlementId) {}

    private Locked lock(UUID tenant, UUID id) {
        return db.query("select id,status,item_name,delivery_date,quantity_per_recipient,recipient_count,settlement_id from gifts.campaigns where tenant_id=? and id=? for update",
                (rs, n) -> new Locked((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getInt(5), rs.getInt(6), (UUID) rs.getObject(7)),
                tenant, id).stream().findFirst().orElseThrow(() -> new NotFoundException("Campaign not found"));
    }

    private void event(GiftsSupport.Caller c, UUID id, String from, String to, String note) {
        db.update("insert into gifts.campaign_events(id,tenant_id,campaign_id,from_status,to_status,by_user,note) values (?,?,?,?,?,?,?)",
                UUID.randomUUID(), c.tenant(), id, from, to, c.userId(), note);
    }

    private CampaignView header(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        int recipients = rs.getInt(12), handedOut = rs.getInt(25);
        return new CampaignView((UUID) rs.getObject(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7),
                recipients, GiftRules.totalQuantity(recipients, rs.getInt(7)), rs.getObject(8, LocalDate.class), rs.getString(9), (UUID) rs.getObject(10), rs.getString(11),
                rs.getString(13), null, null, rs.getBigDecimal(14), (UUID) rs.getObject(18), handedOut, recipients - handedOut,
                rs.getObject(19, OffsetDateTime.class), rs.getObject(20, OffsetDateTime.class),
                rs.getObject(21, OffsetDateTime.class), rs.getObject(22, OffsetDateTime.class), rs.getObject(23, OffsetDateTime.class), rs.getObject(24, OffsetDateTime.class),
                List.of(), List.of());
    }

    CampaignView load(UUID tenant, UUID id) {
        List<CampaignView> found = attach(tenant, db.query(SELECT + "where c.tenant_id=? and c.id=?", this::header, tenant, id));
        if (found.isEmpty()) throw new NotFoundException("Campaign not found");
        return found.get(0);
    }

    private List<CampaignView> attach(UUID tenant, List<CampaignView> headers) {
        if (headers.isEmpty()) return headers;
        String marks = headers.stream().map(h -> "?").collect(Collectors.joining(","));
        Object[] ids = headers.stream().map(CampaignView::id).toArray();
        Map<UUID, List<QuoteView>> quotes = new LinkedHashMap<>();
        db.query("select campaign_id,id,version,supplier_vendor_id,supplier_name,unit_price,total,promised_date,note,status,proposed_at,decided_at from gifts.quotes "
                        + "where campaign_id in (" + marks + ") order by version",
                rs -> { quotes.computeIfAbsent((UUID) rs.getObject(1), k -> new ArrayList<>()).add(new QuoteView((UUID) rs.getObject(2), rs.getInt(3), (UUID) rs.getObject(4),
                        rs.getString(5), GiftRules.money(rs.getBigDecimal(6)), GiftRules.money(rs.getBigDecimal(7)), rs.getObject(8, LocalDate.class), rs.getString(9), rs.getString(10),
                        rs.getObject(11, OffsetDateTime.class), rs.getObject(12, OffsetDateTime.class))); }, ids);
        Map<UUID, List<EventView>> events = new LinkedHashMap<>();
        db.query("select campaign_id,from_status,to_status,note,at from gifts.campaign_events where campaign_id in (" + marks + ") order by at",
                rs -> { events.computeIfAbsent((UUID) rs.getObject(1), k -> new ArrayList<>()).add(new EventView(rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, OffsetDateTime.class))); }, ids);
        return headers.stream().map(h -> {
            List<QuoteView> mine = quotes.getOrDefault(h.id(), List.of());
            QuoteView decided = mine.stream().filter(q -> q.status().equals("APPROVED")).findFirst()
                    .orElse(mine.isEmpty() ? null : mine.get(mine.size() - 1));
            return new CampaignView(h.id(), h.occasion(), h.occasionLabel(), h.itemName(), h.itemDescription(), h.imageUrl(), h.quantityPerRecipient(),
                    h.recipientCount(), h.totalQuantity(), h.deliveryDate(), h.recipientScope(), h.departmentId(), h.departmentName(), h.status(),
                    decided == null ? null : decided.supplierVendorId(), decided == null ? null : decided.supplierName(), h.approvedTotal(), h.settlementId(),
                    h.handedOut(), h.remaining(), h.reminderDueAt(), h.reminderSentAt(), h.createdAt(), h.approvedAt(), h.receivedAt(), h.completedAt(), mine,
                    events.getOrDefault(h.id(), List.of()));
        }).toList();
    }
}
