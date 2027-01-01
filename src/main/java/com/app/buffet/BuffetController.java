package com.app.buffet;

import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/buffets")
class BuffetController {
    private final JdbcTemplate db;
    private final com.app.audit.AuditService audit;
    private final com.app.inventory.application.InventoryService inventory;
    private final com.app.ledger.LedgerApi ledger;
    private final com.app.pricing.PricingApi pricing;
    private final com.app.costallocation.CostAllocationApi allocation;
    private final com.app.vendor.application.ItemSubsidyService itemSubsidies;
    private final com.app.ledger.application.PaymentModeService paymentModes;
    private final java.time.ZoneId zone;
    BuffetController(JdbcTemplate db, com.app.audit.AuditService audit,com.app.inventory.application.InventoryService inventory,
                     com.app.ledger.LedgerApi ledger, com.app.pricing.PricingApi pricing,
                     com.app.costallocation.CostAllocationApi allocation,
                     com.app.vendor.application.ItemSubsidyService itemSubsidies,
                     com.app.ledger.application.PaymentModeService paymentModes,
                     @org.springframework.beans.factory.annotation.Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.zone=java.time.ZoneId.of(zone);
        this.db=db; this.audit=audit; this.inventory=inventory; this.ledger=ledger;
        this.pricing=pricing; this.allocation=allocation; this.itemSubsidies=itemSubsidies; this.paymentModes=paymentModes;
    }

    record CreateSession(@NotNull UUID vendorId,@NotBlank @Size(max=160) String name,String nameEn,@Size(max=1000) String description,String descriptionEn,
        @NotNull OffsetDateTime startsAt,@NotNull OffsetDateTime endsAt,@Positive int capacity) {}
    /** bookedSeats and seatsLeft are what a supervisor reads at the door: how many people have a place, out of how many. */
    record SessionView(UUID id,UUID vendorId,String name,String nameEn,String description,String descriptionEn,OffsetDateTime startsAt,OffsetDateTime endsAt,int capacity,String status,int bookedSeats,int seatsLeft) {}
    record CreateItem(@NotBlank @Size(max=160) String name,String nameEn,@Size(max=1000) String description,String descriptionEn,
        @NotNull @DecimalMin("0.00") @Digits(integer=12,fraction=2) BigDecimal price,@PositiveOrZero int quantity,UUID stockItemId,
        @DecimalMin("0.0001") BigDecimal perPersonQuantity) {}
    record ItemView(UUID id,UUID sessionId,String name,String nameEn,String description,String descriptionEn,BigDecimal price,int quantity,boolean active,
        UUID stockItemId,BigDecimal perPersonQuantity) {}
    record ReserveLine(@NotNull UUID buffetItemId,@Positive int quantity) {}
    /** lines is what the person actually chose; when it is empty the whole open menu is taken for every attendee. */
    /** The three choices a person has at the buffet, exactly as at the restaurant: cash now, cash in a week, or deferred. */
    record ReserveRequest(@Positive int headCount,@NotBlank @Size(max=120) String idempotencyKey,List<ReserveLine> lines,
                          @Pattern(regexp = "CASH|CREDIT_WEEK|TAB|CASH_IN_A_WEEK|DEFERRED") String paymentMode) {}
    record ReservationView(UUID id,UUID sessionId,int headCount,String status,OffsetDateTime createdAt,BigDecimal chargeAmount,
                           BigDecimal companySubsidy,BigDecimal employeePays,OffsetDateTime deliveredAt,String deliveredBy,
                           String paymentMode,OffsetDateTime cashDueAt) {}
    record MyReservationView(UUID id,UUID sessionId,String sessionName,String sessionNameEn,int headCount,String status,OffsetDateTime startsAt,OffsetDateTime endsAt,BigDecimal chargeAmount,OffsetDateTime deliveredAt,String deliveredBy,
                             String paymentMode,OffsetDateTime cashDueAt,BigDecimal employeePays,boolean cashCollected) {}
    /** One reservation as the person handing the food over sees it. */
    record StaffReservationView(UUID id,UUID sessionId,UUID employeeId,String employeeName,int headCount,String status,
                                OffsetDateTime createdAt,OffsetDateTime deliveredAt,String deliveredBy,
                                BigDecimal chargeAmount,BigDecimal companySubsidy,BigDecimal employeePays,
                                String paymentMode,OffsetDateTime cashDueAt,OffsetDateTime cashCollectedAt,
                                Integer attendedCount,OffsetDateTime attendedAt,String attendedBy) {}
    record ConsumptionLine(String name,int quantity,BigDecimal amount) {}
    record ConsumptionRow(UUID reservationId,String employeeName,int headCount,OffsetDateTime deliveredAt,String deliveredBy,
                          BigDecimal itemsTotal,List<ConsumptionLine> lines) {}
    record ConsumptionView(UUID sessionId,OffsetDateTime from,OffsetDateTime to,int reservations,int headCount,
                           BigDecimal itemsTotal,List<ConsumptionRow> rows) {}
    record StatusRequest(@NotBlank String status) {}
    record QuoteLinesRequest(@Positive int headCount,List<ReserveLine> lines) {}
    record PriceView(BigDecimal itemsTotal,BigDecimal companySubsidy,BigDecimal employeePays) {}
    record Picked(UUID id,String name,BigDecimal price,int quantity,int available) {}

    /**
     * The sessions, for everyone who books or runs one. A driver has no business here: he carries a meal, not a seat.
     */
    @GetMapping @PreAuthorize("!hasRole('DRIVER')") List<SessionView> list() {
        UUID tenant = TenantContext.require();
        UUID mine = isOperator() ? myBuffetVendor(tenant) : null;
        if (isOperator() && mine == null) return List.of();
        return db.query("select s.id,s.vendor_id,s.name,s.name_en,s.description,s.description_en,s.starts_at,s.ends_at,s.capacity,s.status,"
            + "coalesce((select sum(r.head_count) from buffet_reservations r where r.session_id=s.id and r.status in ('CONFIRMED','DELIVERED')),0) booked "
            + "from buffet_sessions s where s.tenant_id=? and (?::uuid is null or s.vendor_id=?) order by s.starts_at desc",
            (rs,n)->session(rs),tenant,mine,mine);
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER','SUPER_ADMIN','BUFFET_OPERATOR')")
    SessionView create(@Valid @RequestBody CreateSession r) {
        if(!r.endsAt().isAfter(r.startsAt())) throw new IllegalArgumentException("Buffet end must be after start");
        UUID tenant=TenantContext.require();
        if(isOperator()&&!r.vendorId().equals(myBuffetVendor(tenant))) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"You can only run a buffet for your own vendor");
        if(db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and id=?",Integer.class,tenant,r.vendorId())==0)
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Vendor not found");
        // Who may run this buffet is settled first: a time in the past is only the next complaint, and the door matters more.
        if(!r.startsAt().isAfter(OffsetDateTime.now()))
            throw new com.app.shared.DomainException("SESSION_IN_PAST: the session starts at "+r.startsAt()+" which has already passed; pick a coming day");
        UUID id=UUID.randomUUID();
        db.update("insert into buffet_sessions(id,tenant_id,vendor_id,name,name_ar,name_en,description,description_en,starts_at,ends_at,capacity) values(?,?,?,?,?,?,?,?,?,?,?)",
            id,tenant,r.vendorId(),r.name().trim(),r.name().trim(),r.nameEn()==null?null:r.nameEn().trim(),r.description(),
            r.descriptionEn()==null?null:r.descriptionEn().trim(),r.startsAt(),r.endsAt(),r.capacity());
        audit.record(actor(), "BUFFET_CREATED","BUFFET_SESSION",id.toString(),"{}");
        return get(id);
    }
    @GetMapping("/{id}") SessionView get(@PathVariable UUID id) {
        return db.query("select s.id,s.vendor_id,s.name,s.name_en,s.description,s.description_en,s.starts_at,s.ends_at,s.capacity,s.status,"
            + "coalesce((select sum(r.head_count) from buffet_reservations r where r.session_id=s.id and r.status in ('CONFIRMED','DELIVERED')),0) booked "
            + "from buffet_sessions s where s.tenant_id=? and s.id=?",
            (rs,n)->session(rs),TenantContext.require(),id).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
    }
    @PatchMapping("/{id}/status") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER','SUPER_ADMIN','BUFFET_OPERATOR')")
    @Transactional
    SessionView status(@PathVariable UUID id,@Valid @RequestBody StatusRequest r) {
        if(!List.of("OPEN","CLOSED","CANCELLED").contains(r.status())) throw new IllegalArgumentException("Invalid buffet status");
        UUID tenant=TenantContext.require();
        requireOwnBuffet(tenant,id);
        db.query("select id from buffet_sessions where tenant_id=? and id=? for update",(rs,n)->rs.getObject(1,UUID.class),tenant,id)
            .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        if(r.status().equals("CANCELLED")) cancelReservations(id,tenant);
        db.update("update buffet_sessions set status=?,updated_at=now() where tenant_id=? and id=?",r.status(),TenantContext.require(),id);
        audit.record(actor(),"BUFFET_STATUS_CHANGED","BUFFET_SESSION",id.toString(),"{\"status\":\""+r.status()+"\"}");
        return get(id);
    }
    @PostMapping("/{id}/items") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER','SUPER_ADMIN','BUFFET_OPERATOR')") @Transactional
    ItemView addItem(@PathVariable UUID id,@Valid @RequestBody CreateItem r) {
        UUID tenant=TenantContext.require();
        requireOwnBuffet(tenant,id);
        db.query("select id from buffet_sessions where tenant_id=? and id=? for update",(rs,n)->rs.getObject(1,UUID.class),tenant,id)
            .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        SessionView session=get(id); UUID item=UUID.randomUUID();
        if(!session.status().equals("OPEN")||!session.endsAt().isAfter(OffsetDateTime.now()))
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet is not accepting menu changes");
        // A dish price is pounds and piastres: three decimals are refused for what they are, not rounded away in silence.
        java.math.BigDecimal price=com.app.shared.Money.typed(r.price(),"the dish price");
        if(r.stockItemId()!=null){
            if(r.perPersonQuantity()==null||r.perPersonQuantity().signum()<=0) throw new IllegalArgumentException("Per-person stock quantity is required when linking inventory");
            Integer stockExists=db.queryForObject("select count(*) from inventory.stock_items where tenant_id=? and vendor_id=? and id=? and active=true",
                Integer.class,tenant,session.vendorId(),r.stockItemId());
            if(stockExists==null||stockExists==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Stock item does not belong to this buffet vendor");
        }else if(r.perPersonQuantity()!=null) throw new IllegalArgumentException("Stock item is required when setting per-person stock quantity");
        db.update("insert into buffet_items(id,tenant_id,session_id,name,name_ar,name_en,description,description_en,price,quantity,stock_item_id,per_person_quantity) values(?,?,?,?,?,?,?,?,?,?,?,?)",
            item,tenant,id,r.name().trim(),r.name().trim(),r.nameEn()==null?null:r.nameEn().trim(),r.description(),
            r.descriptionEn()==null?null:r.descriptionEn().trim(),price,r.quantity(),r.stockItemId(),r.perPersonQuantity());
        return items(id).stream().filter(x->x.id().equals(item)).findFirst().orElseThrow();
    }
    @GetMapping("/{id}/items") List<ItemView> items(@PathVariable UUID id) {
        UUID tenant=TenantContext.require(); get(id);
        return db.query("select id,session_id,name,name_en,description,description_en,price,quantity,active,stock_item_id,per_person_quantity from buffet_items where tenant_id=? and session_id=? order by name",
            (rs,n)->new ItemView(rs.getObject("id",UUID.class),rs.getObject("session_id",UUID.class),rs.getString("name"),
                rs.getString("name_en"),rs.getString("description"),rs.getString("description_en"),rs.getBigDecimal("price"),rs.getInt("quantity"),rs.getBoolean("active"),
                rs.getObject("stock_item_id",UUID.class),rs.getBigDecimal("per_person_quantity")),tenant,id);
    }
    @PostMapping("/{id}/reserve") @ResponseStatus(HttpStatus.CREATED) @Transactional
    ReservationView reserve(@PathVariable UUID id,@Valid @RequestBody ReserveRequest r) {
        UUID tenant=TenantContext.require(), user=actor();
        UUID employee=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,user).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"Employee profile required"));
        var previous=db.query("select id,session_id,employee_id,head_count,status,created_at,charge_amount,company_subsidy,employee_pays,payment_mode,cash_due_at from buffet_reservations where tenant_id=? and idempotency_key=?",
            (rs,n)->new Object[]{rs.getObject("id",UUID.class),rs.getObject("session_id",UUID.class),rs.getObject("employee_id",UUID.class),
                rs.getInt("head_count"),rs.getString("status"),rs.getObject("created_at",OffsetDateTime.class),rs.getBigDecimal("charge_amount"),
                rs.getBigDecimal("company_subsidy"),rs.getBigDecimal("employee_pays"),rs.getString("payment_mode"),rs.getObject("cash_due_at",OffsetDateTime.class)},tenant,r.idempotencyKey());
        if(!previous.isEmpty()) {
            Object[] x=previous.get(0);
            if(!employee.equals(x[2]) || !id.equals(x[1]) || ((Integer)x[3])!=r.headCount()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Idempotency key already used for a different reservation");
            return new ReservationView((UUID)x[0],(UUID)x[1],(Integer)x[3],(String)x[4],(OffsetDateTime)x[5],(BigDecimal)x[6],(BigDecimal)x[7],(BigDecimal)x[8],null,null,(String)x[9],(OffsetDateTime)x[10]);
        }
        // The booking keeps the word the person chose: cash now, cash in a week, or the tab.
        String mode=normaliseMode(r.paymentMode()==null?paymentModes.mode(tenant).name():r.paymentMode());
        if(weekCash(mode)) {
            // The week is a favour from whoever collects, not a right: a week that is already late stops a new one, and
            // the office boy's late weeks count too, so nobody escapes by carrying two doors' worth of debt.
            Integer open=db.queryForObject("""
                select count(*) from buffet_reservations where tenant_id=? and employee_id=? and payment_mode in ('CASH_IN_A_WEEK','CREDIT_WEEK')
                  and cash_collected_at is null and week_block_waived_at is null and status in ('CONFIRMED','DELIVERED')
                  and cash_due_at is not null and cash_due_at < now()
                """,Integer.class,tenant,employee);
            if(open!=null&&open>0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
                "CREDIT_WEEK_UNSETTLED (CASH_IN_A_WEEK_UNSETTLED): the previous week's cash was not collected yet");
        }
        Integer capacity=db.query("select capacity from buffet_sessions where tenant_id=? and id=? and status='OPEN' and ends_at>now() for update",
            (rs,n)->rs.getInt(1),tenant,id).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet is unavailable"));
        Integer booked=db.queryForObject("select coalesce(sum(head_count),0) from buffet_reservations where tenant_id=? and session_id=? and status='CONFIRMED'",Integer.class,tenant,id);
        if(booked+r.headCount()>capacity) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet capacity exceeded");

        List<Picked> picked=pick(tenant,id,r.headCount(),r.lines(),true);
        Object[] priced=priced(tenant,employee,id,picked);
        com.app.shared.Money itemsTotal=(com.app.shared.Money)priced[0];
        var allocated=(com.app.costallocation.AllocationResult)priced[1];
        com.app.shared.Money employeePays=(com.app.shared.Money)priced[2], companySubsidy=(com.app.shared.Money)priced[3];
        java.time.ZonedDateTime now=(java.time.ZonedDateTime)priced[4];

        UUID rid=UUID.randomUUID();
        db.update("insert into buffet_reservations(id,tenant_id,session_id,employee_id,head_count,idempotency_key,charge_amount,company_subsidy,employee_pays,payment_mode,cash_due_at) values(?,?,?,?,?,?,?,?,?,?,?)",
            rid,tenant,id,employee,r.headCount(),r.idempotencyKey(),itemsTotal.amount(),companySubsidy.amount(),employeePays.amount(),mode,
            weekCash(mode)?now.toOffsetDateTime().plusDays(7):null);
        for(Picked p:picked) {
            db.update("update buffet_items set quantity=quantity-? where tenant_id=? and id=?",p.quantity(),tenant,p.id());
            db.update("insert into buffet_reservation_items(id,tenant_id,reservation_id,buffet_item_id,quantity) values(?,?,?,?,?)",
                UUID.randomUUID(),tenant,rid,p.id(),p.quantity());
        }
        if(employeePays.isPositive()||companySubsidy.isPositive()) {
            var posted=ledger.postBuffetReservationCharge(tenant,rid,allocated,"CASH".equals(mode),user,"buffet-reservation:"+rid);
            db.update("update buffet_reservations set charge_transaction_id=? where tenant_id=? and id=?",posted.transactionId(),tenant,rid);
        }
        List<com.app.inventory.StockReservationView.Line> stockLines=db.query(
            "select stock_item_id,name,per_person_quantity from buffet_items where tenant_id=? and session_id=? and active=true and stock_item_id is not null",
            (rs,n)->new com.app.inventory.StockReservationView.Line(rs.getObject(1,UUID.class),rs.getString(2),
                rs.getBigDecimal(3).multiply(BigDecimal.valueOf(r.headCount()))),tenant,id);
        if(!stockLines.isEmpty()){
            var stockReservation=inventory.reserve(tenant,rid,stockLines);
            db.update("update buffet_reservations set inventory_reservation_id=? where tenant_id=? and id=?",stockReservation.id(),tenant,rid);
        }
        audit.record(user,"BUFFET_RESERVED","BUFFET_SESSION",id.toString(),"{\"headCount\":"+r.headCount()+"}");
        return new ReservationView(rid,id,r.headCount(),"CONFIRMED",OffsetDateTime.now(),itemsTotal.amount(),companySubsidy.amount(),employeePays.amount(),null,null,mode,
            weekCash(mode)?OffsetDateTime.now().plusDays(7):null);
    }

    /** The price the person sees before confirming: same engine, same order, nothing booked. */
    @PostMapping("/{id}/quote") PriceView quote(@PathVariable UUID id,@Valid @RequestBody QuoteLinesRequest r) {
        UUID tenant=TenantContext.require();
        UUID employee=employeeId(tenant);
        List<Picked> picked=pick(tenant,id,r.headCount(),r.lines(),false);
        Object[] priced=priced(tenant,employee,id,picked);
        return new PriceView(((com.app.shared.Money)priced[0]).amount(),((com.app.shared.Money)priced[3]).amount(),((com.app.shared.Money)priced[2]).amount());
    }

    private List<Picked> pick(UUID tenant,UUID sessionId,int headCount,List<ReserveLine> lines,boolean lock) {
        String suffix=lock?" for update":"";
        List<Picked> picked=new java.util.ArrayList<>();
        if(lines==null||lines.isEmpty()) {
            picked.addAll(db.query("select id,name,price,quantity from buffet_items where tenant_id=? and session_id=? and active=true order by id"+suffix,
                (rs,n)->new Picked(rs.getObject(1,UUID.class),rs.getString(2),rs.getBigDecimal(3),headCount,rs.getInt(4)),tenant,sessionId));
        } else {
            for(ReserveLine line:lines) {
                Picked p=db.query("select id,name,price,quantity from buffet_items where tenant_id=? and session_id=? and id=? and active=true"+suffix,
                    (rs,n)->new Picked(rs.getObject(1,UUID.class),rs.getString(2),rs.getBigDecimal(3),line.quantity(),rs.getInt(4)),tenant,sessionId,line.buffetItemId())
                    .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet item not found"));
                picked.add(p);
            }
        }
        for(Picked p:picked) if(p.available()<p.quantity())
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet item quantity is insufficient: "+p.name());
        return picked;
    }

    /** Item flag first, then the company policies, then the employee's limits: the same order as a normal order. */
    private Object[] priced(UUID tenant,UUID employee,UUID sessionId,List<Picked> picked) {
        com.app.shared.Money itemsTotal=com.app.shared.Money.zero(com.app.shared.Money.EGP);
        int totalQuantity=0;
        List<com.app.pricing.QuoteLine> quoteLines=new java.util.ArrayList<>();
        for(Picked p:picked) {
            com.app.shared.Money lineTotal=com.app.shared.Money.of(p.price(),com.app.shared.Money.EGP).times(BigDecimal.valueOf(p.quantity()));
            itemsTotal=itemsTotal.plus(lineTotal);
            totalQuantity+=p.quantity();
            quoteLines.add(new com.app.pricing.QuoteLine(p.id().toString(), com.app.pricing.ServiceType.INTERNAL_PAID, p.id().toString(),
                null, sessionId.toString(), lineTotal));
        }
        java.time.ZonedDateTime now=java.time.ZonedDateTime.now(zone);
        var remaining=ledger.remainingAllowance(tenant,employee,now);
        String departmentId=db.query("select department_id from company.employees where tenant_id=? and id=?",
            (rs,n)->rs.getString(1),tenant,employee).stream().findFirst().orElse(null);
        var flags=itemSubsidies.flagsFor(tenant,picked.stream().map(p->p.id().toString()).toList());
        var quote=pricing.quote(tenant,new com.app.pricing.QuoteRequest(com.app.shared.Money.EGP,departmentId,now,quoteLines,
            com.app.shared.Money.zero(com.app.shared.Money.EGP),
            new com.app.pricing.EmployeeLimits(remaining.perOrderCap(),remaining.daily(),remaining.monthly()),flags));
        var allocated=allocation.allocate(new com.app.costallocation.AllocationRequest(com.app.shared.Money.EGP,
            List.of(new com.app.costallocation.Participant(employee,itemsTotal,totalQuantity)),null,
            com.app.costallocation.SharedAmount.of(com.app.shared.Money.zero(com.app.shared.Money.EGP),com.app.costallocation.AllocationRule.EQUAL),null,
            com.app.costallocation.SharedAmount.of(quote.totalSubsidy(),com.app.costallocation.AllocationRule.EQUAL)));
        var mine=allocated.lines().get(0);
        return new Object[]{itemsTotal,allocated,mine.employeePays(),mine.companySubsidy(),now};
    }

    @GetMapping("/me/buffet-reservations")
    List<MyReservationView> myReservations(){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        return db.query("""
            select r.id,r.session_id,s.name,s.name_en,r.head_count,r.status,s.starts_at,s.ends_at,r.charge_amount,
                   r.delivered_at,(select e.full_name from company.employees e where e.id=r.delivered_by) as delivered_by_name,
                   r.payment_mode,r.cash_due_at,r.employee_pays,r.cash_collected_at
            from buffet_reservations r join buffet_sessions s on s.id=r.session_id and s.tenant_id=r.tenant_id
            where r.tenant_id=? and r.employee_id=? order by r.created_at desc
            """,(rs,n)->new MyReservationView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),
                rs.getInt(5),rs.getString(6),rs.getObject(7,OffsetDateTime.class),rs.getObject(8,OffsetDateTime.class),rs.getBigDecimal(9),
                rs.getObject(10,OffsetDateTime.class),rs.getString(11),rs.getString(12),rs.getObject(13,OffsetDateTime.class),
                rs.getBigDecimal(14),rs.getObject(15,OffsetDateTime.class)!=null),tenant,employee);
    }

    /**
     * The reservations of one buffet, for the people who hand the food over: the buffet operator of that vendor, the
     * office, the coordinator and the administrator. The employee's own view is /me/buffet-reservations.
     */
    @GetMapping("/{sessionId}/reservations")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','BUFFET_OPERATOR','OFFICE_PROVIDER','SERVICE_COORDINATOR')")
    List<StaffReservationView> sessionReservations(@PathVariable UUID sessionId,@RequestParam(required=false) String status) {
        UUID tenant=TenantContext.require();
        requireOwnBuffet(tenant,sessionId);
        get(sessionId);
        return db.query("""
            select r.id,r.session_id,r.employee_id,e.full_name,r.head_count,r.status,r.created_at,r.delivered_at,
                   (select d.full_name from company.employees d where d.id=r.delivered_by) as delivered_by_name,
                   r.charge_amount,r.company_subsidy,r.employee_pays,r.payment_mode,r.cash_due_at,r.cash_collected_at,
                   r.attended_count,r.attended_at,
                   (select a.full_name from company.employees a where a.id=r.attended_by) as attended_by_name
            from buffet_reservations r
            join company.employees e on e.id=r.employee_id and e.tenant_id=r.tenant_id
            where r.tenant_id=? and r.session_id=? and (?::text is null or r.status=?)
            order by r.created_at
            """,(rs,n)->new StaffReservationView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),
                rs.getString(4),rs.getInt(5),rs.getString(6),rs.getObject(7,OffsetDateTime.class),rs.getObject(8,OffsetDateTime.class),
                rs.getString(9),rs.getBigDecimal(10),rs.getBigDecimal(11),rs.getBigDecimal(12),rs.getString(13),
                rs.getObject(14,OffsetDateTime.class),rs.getObject(15,OffsetDateTime.class),
                rs.getObject(16,Integer.class),rs.getObject(17,OffsetDateTime.class),rs.getString(18)),tenant,sessionId,status,status);
    }

    record AttendRequest(@Min(0) Integer count) {}

    /**
     * Who came. The operator marks the person in on the order, with the number of people who actually turned up - the
     * number the kitchen counts at the counter. It is a record, not a re-price: the charge stays what the order was
     * priced at, and marking the same order again corrects the number instead of adding a second attendance.
     */
    @PostMapping("/{sessionId}/reservations/{reservationId}/attend")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','BUFFET_OPERATOR','OFFICE_PROVIDER','SERVICE_COORDINATOR')")
    @Transactional
    StaffReservationView attend(@PathVariable UUID sessionId,@PathVariable UUID reservationId,@RequestBody(required=false) AttendRequest r) {
        UUID tenant=TenantContext.require(), user=actor();
        requireOwnBuffet(tenant,sessionId);
        var rows=db.query("""
            select r.head_count,r.status from buffet_reservations r
            where r.tenant_id=? and r.session_id=? and r.id=? for update
            """,(rs,n)->new Object[]{rs.getInt(1),rs.getString(2)},tenant,sessionId,reservationId);
        if(rows.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        Object[] row=rows.get(0);
        if("CANCELLED".equals(row[1])) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
            "RESERVATION_CANCELLED: nothing was consumed");
        int booked=(Integer)row[0];
        int count=r==null||r.count()==null?booked:r.count();
        // The order was priced for the people it was booked for: somebody who came with a friend is a second order, not
        // a number this button can invent.
        if(count<0||count>booked) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
            "ATTENDED_COUNT_INVALID: the order is for "+booked+" people, so the number who came is between 0 and "+booked);
        UUID me=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,user).stream().findFirst().orElse(null);
        db.update("update buffet_reservations set attended_count=?,attended_at=now(),attended_by=? where tenant_id=? and id=?",
            count,me,tenant,reservationId);
        audit.record(user,"BUFFET_RESERVATION_ATTENDED","BUFFET_RESERVATION",reservationId.toString(),
            "{\"attended\":"+count+",\"booked\":"+booked+"}");
        return oneReservation(tenant,sessionId,reservationId);
    }

    /** Handing one reservation over. The second press is not a second handover: it says ALREADY_DELIVERED. */
    @PostMapping("/{sessionId}/reservations/{reservationId}/deliver")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','BUFFET_OPERATOR','OFFICE_PROVIDER','SERVICE_COORDINATOR')")
    @Transactional
    StaffReservationView deliver(@PathVariable UUID sessionId,@PathVariable UUID reservationId) {
        UUID tenant=TenantContext.require(), user=actor();
        requireOwnBuffet(tenant,sessionId);
        var rows=db.query("""
            select r.status,r.delivered_at,r.delivered_by from buffet_reservations r
            where r.tenant_id=? and r.session_id=? and r.id=? for update
            """,(rs,n)->new Object[]{rs.getString(1),rs.getObject(2,OffsetDateTime.class),rs.getObject(3,UUID.class)},tenant,sessionId,reservationId);
        if(rows.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        Object[] row=rows.get(0);
        String status=(String)row[0];
        if("DELIVERED".equals(status)) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
            "ALREADY_DELIVERED: this reservation was handed over on "+row[1]);
        if(!"CONFIRMED".equals(status)) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
            "RESERVATION_NOT_DELIVERABLE: the reservation is "+status);
        UUID me=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,user).stream().findFirst().orElse(null);
        db.update("update buffet_reservations set status='DELIVERED',delivered_at=coalesce(delivered_at,now()),delivered_by=coalesce(delivered_by,?) where tenant_id=? and id=?",
            me,tenant,reservationId);
        audit.record(user,"BUFFET_RESERVATION_DELIVERED","BUFFET_RESERVATION",reservationId.toString(),"{}");
        return oneReservation(tenant,sessionId,reservationId);
    }

    /**
     * The counter taking the money. Two ways a reservation is paid in cash: CASH at the moment the order is confirmed -
     * the money is handed over then, so it is recorded and the order is closed without a second posting - and the week's
     * cash (CASH_IN_A_WEEK / CREDIT_WEEK), which the counter collects after the meal and which credits the person's
     * account. A DEFERRED order is the company's: nothing is collected at the counter, it is settled with the operator.
     */
    @PostMapping("/{sessionId}/reservations/{reservationId}/collect-cash")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','BUFFET_OPERATOR','OFFICE_PROVIDER')")
    @Transactional
    StaffReservationView collectCash(@PathVariable UUID sessionId,@PathVariable UUID reservationId) {
        UUID tenant=TenantContext.require(), user=actor();
        requireOwnBuffet(tenant,sessionId);
        var rows=db.query("""
            select r.employee_id,r.employee_pays,r.payment_mode,r.cash_collected_at,r.status from buffet_reservations r
            where r.tenant_id=? and r.session_id=? and r.id=? for update
            """,(rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getBigDecimal(2),rs.getString(3),
                rs.getObject(4,OffsetDateTime.class),rs.getString(5)},tenant,sessionId,reservationId);
        if(rows.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        Object[] row=rows.get(0);
        String mode=(String)row[2];
        boolean cashAtTheCounter="CASH".equals(mode), weekCash=weekCash(mode);
        if(!cashAtTheCounter&&!weekCash){
            if("DEFERRED".equals(mode)||"TAB".equals(mode))
                throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
                    "DEFERRED_PAYMENT: the company pays this buffet order, and it is settled with the operator in the settlement; nothing is collected at the counter");
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
                "NOT_CASH_PAYMENT: this reservation is "+mode+", so there is no cash to collect at the counter");
        }
        // The second press is not a second collection: it says so, the way a repeated credit collection does.
        if(row[3]!=null) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
            "ALREADY_COLLECTED: the week's cash for this reservation was collected on "+row[3]);
        if("CANCELLED".equals(row[4])) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
            "RESERVATION_CANCELLED: nothing was consumed");
        // The week's cash is money handed over after the meal, so there is nothing to collect until the food is in the
        // person's hands. Cash paid at the counter is handed over when the order is confirmed, so it is collectable then.
        if(weekCash&&!"DELIVERED".equals(row[4])) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
            "NOT_DELIVERED: the reservation is "+row[4]+"; collect the week's cash after the meal is handed over");
        java.math.BigDecimal pays=(java.math.BigDecimal)row[1];
        if(pays==null||pays.signum()<=0) return oneReservation(tenant,sessionId,reservationId);
        if(cashAtTheCounter){
            // The money was handed over when the order was placed: record that it arrived and close the order. No second
            // posting - the charge for the meal is the one that was already made, and a second one would bill it twice.
            UUID collectedBy=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
                (rs,n)->rs.getObject(1,UUID.class),tenant,user).stream().findFirst().orElse(null);
            db.update("update buffet_reservations set cash_collected_at=now(),cash_collected_by=? where tenant_id=? and id=?",
                collectedBy,tenant,reservationId);
            audit.record(user,"BUFFET_CASH_COLLECTED","BUFFET_RESERVATION",reservationId.toString(),"{\"amount\":\""+pays.toPlainString()+"\"}");
            return oneReservation(tenant,sessionId,reservationId);
        }
        UUID me=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,user).stream().findFirst().orElse(null);
        var posted=ledger.postPayment(tenant,(UUID)row[0],reservationId,com.app.shared.Money.of(pays,com.app.shared.Money.EGP),
            com.app.ledger.PaymentChannel.CASH,me,user,"buffet-cash:"+reservationId);
        db.update("update buffet_reservations set cash_collected_at=now(),cash_collected_by=?,cash_transaction_id=? where tenant_id=? and id=?",
            me,posted.transactionId(),tenant,reservationId);
        audit.record(user,"BUFFET_WEEK_CASH_COLLECTED","BUFFET_RESERVATION",reservationId.toString(),"{\"amount\":\""+pays.toPlainString()+"\"}");
        return oneReservation(tenant,sessionId,reservationId);
    }

    private StaffReservationView oneReservation(UUID tenant,UUID sessionId,UUID reservationId) {
        return sessionReservations(sessionId,null).stream().filter(r->r.id().equals(reservationId)).findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /**
     * Lifting the week's block for one outstanding reservation, by an administrator, with the reason on record. The
     * person carrying the money asked for it; the company answers, and the answer stays in the audit trail.
     */
    record WaiverRequest(@NotBlank @Size(max=300) String reason) {}

    @PostMapping("/{sessionId}/reservations/{reservationId}/waive-week-block")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    @Transactional
    StaffReservationView waiveWeekBlock(@PathVariable UUID sessionId,@PathVariable UUID reservationId,
                                        @Valid @RequestBody WaiverRequest r) {
        UUID tenant=TenantContext.require(), user=actor();
        requireOwnBuffet(tenant,sessionId);
        UUID employee=db.query("""
            select employee_id from buffet_reservations
            where tenant_id=? and session_id=? and id=? and payment_mode in ('CASH_IN_A_WEEK','CREDIT_WEEK') and cash_collected_at is null
            """,(rs,n)->rs.getObject(1,UUID.class),tenant,sessionId,reservationId).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
                "NOT_OPEN_WEEK_CASH: only an uncollected week's cash can be waived"));
        // The block is on the person, so the waiver is on the person: every week they still owe stops blocking them.
        db.update("""
            update buffet_reservations set week_block_waived_at=now(),week_block_waived_by=?,week_block_waiver_reason=?
            where tenant_id=? and employee_id=? and payment_mode in ('CASH_IN_A_WEEK','CREDIT_WEEK') and cash_collected_at is null
            """,user,r.reason().trim(),tenant,employee);
        audit.record(user,"BUFFET_WEEK_BLOCK_WAIVED","BUFFET_RESERVATION",reservationId.toString(),"{\"reason\":\""+r.reason().trim().replace("\"","'")+"\"}");
        return oneReservation(tenant,sessionId,reservationId);
    }

    /**
     * What was actually taken from the buffet: the reservations that were handed over, with their lines. A reservation
     * that was cancelled or never handed over is not consumption, so it is not in here.
     */
    @GetMapping("/{sessionId}/consumption")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','BUFFET_OPERATOR','OFFICE_PROVIDER','SERVICE_COORDINATOR')")
    ConsumptionView consumption(@PathVariable UUID sessionId,@RequestParam(required=false) OffsetDateTime from,
                                @RequestParam(required=false) OffsetDateTime to) {
        UUID tenant=TenantContext.require();
        requireOwnBuffet(tenant,sessionId);
        get(sessionId);
        List<Object[]> head=db.query("""
            select r.id,e.full_name,r.head_count,r.delivered_at,
                   (select d.full_name from company.employees d where d.id=r.delivered_by) as delivered_by_name,
                   r.charge_amount
            from buffet_reservations r join company.employees e on e.id=r.employee_id and e.tenant_id=r.tenant_id
            where r.tenant_id=? and r.session_id=? and r.status='DELIVERED'
              and (?::timestamptz is null or r.delivered_at>=?) and (?::timestamptz is null or r.delivered_at<=?)
            order by r.delivered_at
            """,(rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getString(2),rs.getInt(3),rs.getObject(4,OffsetDateTime.class),
                rs.getString(5),rs.getBigDecimal(6)},tenant,sessionId,from,from,to,to);
        List<ConsumptionRow> rows=new java.util.ArrayList<>();
        int headCount=0; BigDecimal total=BigDecimal.ZERO;
        for(Object[] h:head){
            UUID rid=(UUID)h[0];
            List<ConsumptionLine> lines=db.query("""
                select i.name,ri.quantity,coalesce(i.price,0)*ri.quantity
                from buffet_reservation_items ri join buffet_items i on i.id=ri.buffet_item_id and i.tenant_id=ri.tenant_id
                where ri.tenant_id=? and ri.reservation_id=? order by i.name
                """,(rs,n)->new ConsumptionLine(rs.getString(1),rs.getInt(2),rs.getBigDecimal(3)),tenant,rid);
            rows.add(new ConsumptionRow(rid,(String)h[1],(Integer)h[2],(OffsetDateTime)h[3],(String)h[4],(BigDecimal)h[5],lines));
            headCount+=(Integer)h[2];
            total=total.add((BigDecimal)h[5]);
        }
        return new ConsumptionView(sessionId,from,to,rows.size(),headCount,total,rows);
    }

    @PostMapping("/{sessionId}/reservations/{reservationId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void cancelReservation(@PathVariable UUID sessionId,@PathVariable UUID reservationId){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        // The cashier pressed collect on the wrong person, or the food went back: an administrator can undo a
        // reservation that was already handed over, and the money goes back with it. An employee only touches his own.
        boolean undo = canUndoDelivered();
        var rows=undo
            ? db.query("""
                select r.inventory_reservation_id,r.status,s.ends_at,r.charge_transaction_id,r.cash_transaction_id from buffet_reservations r
                join buffet_sessions s on s.id=r.session_id and s.tenant_id=r.tenant_id
                where r.tenant_id=? and r.session_id=? and r.id=? for update of r
                """,(rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,OffsetDateTime.class),rs.getObject(4,UUID.class),rs.getObject(5,UUID.class)},tenant,sessionId,reservationId)
            : db.query("""
                select r.inventory_reservation_id,r.status,s.ends_at,r.charge_transaction_id,r.cash_transaction_id from buffet_reservations r
                join buffet_sessions s on s.id=r.session_id and s.tenant_id=r.tenant_id
                where r.tenant_id=? and r.session_id=? and r.id=? and r.employee_id=? for update of r
                """,(rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,OffsetDateTime.class),rs.getObject(4,UUID.class),rs.getObject(5,UUID.class)},tenant,sessionId,reservationId,employee);
        if(rows.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        Object[] row=rows.get(0);
        if(!"CONFIRMED".equals(row[1]) && !(undo && "DELIVERED".equals(row[1])))
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Reservation is not cancellable");
        if(!undo && !((OffsetDateTime)row[2]).isAfter(OffsetDateTime.now())) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet has already ended");
        UUID inventoryId=(UUID)row[0];
        if(inventoryId!=null) inventory.release(tenant,inventoryId);
        restoreBuffetItemQuantities(tenant,reservationId);
        UUID chargeTx=(UUID)row[3],cashTx=(UUID)row[4];
        if(chargeTx!=null) ledger.reverse(tenant,chargeTx,com.app.ledger.TransactionType.CANCELLATION_ADJUSTMENT,actor(),"buffet-cancel:"+reservationId);
        // A reservation already paid at the counter gives the cash back too, or the reversal leaves the payment behind.
        if(undo&&cashTx!=null) ledger.reverse(tenant,cashTx,com.app.ledger.TransactionType.CANCELLATION_ADJUSTMENT,actor(),"buffet-cancel-cash:"+reservationId);
        db.update("update buffet_reservations set status='CANCELLED' where tenant_id=? and id=?",tenant,reservationId);
        audit.record(actor(),"BUFFET_RESERVATION_CANCELLED","BUFFET_RESERVATION",reservationId.toString(),
            undo?"{\"undo\":\"delivered reservation cancelled by an administrator\"}":"{}");
    }

    private void cancelReservations(UUID sessionId,UUID tenant){
        List<Object[]> rows=db.query("select id,inventory_reservation_id,charge_transaction_id from buffet_reservations where tenant_id=? and session_id=? and status='CONFIRMED' for update",
            (rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class)},tenant,sessionId);
        for(Object[] row:rows){
            UUID reservationId=(UUID)row[0],inventoryId=(UUID)row[1],chargeTx=(UUID)row[2];
            if(inventoryId!=null) inventory.release(tenant,inventoryId);
            restoreBuffetItemQuantities(tenant,reservationId);
            if(chargeTx!=null) ledger.reverse(tenant,chargeTx,com.app.ledger.TransactionType.CANCELLATION_ADJUSTMENT,actor(),"buffet-session-cancel:"+reservationId);
            db.update("update buffet_reservations set status='CANCELLED' where tenant_id=? and id=?",tenant,reservationId);
        }
    }


    private void restoreBuffetItemQuantities(UUID tenant,UUID reservationId){
        List<Object[]> rows=db.query("select buffet_item_id,quantity from buffet_reservation_items where tenant_id=? and reservation_id=?",
            (rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getInt(2)},tenant,reservationId);
        for(Object[] row:rows) db.update("update buffet_items set quantity=quantity+? where tenant_id=? and id=?",
            (Integer)row[1],tenant,(UUID)row[0]);
    }

    private UUID employeeId(UUID tenant){
        return db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,actor()).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"Employee profile required"));
    }

    private SessionView session(java.sql.ResultSet rs)throws java.sql.SQLException {
        return new SessionView(rs.getObject("id",UUID.class),rs.getObject("vendor_id",UUID.class),rs.getString("name"),rs.getString("name_en"),rs.getString("description"),rs.getString("description_en"),
            rs.getObject("starts_at",OffsetDateTime.class),rs.getObject("ends_at",OffsetDateTime.class),rs.getInt("capacity"),rs.getString("status"),
            rs.getInt("booked"),rs.getInt("capacity")-rs.getInt("booked"));
    }
    /**
     * The word the person chose, kept as they chose it. The three choices are cash now, cash in a week, and the tab; a
     * booking that quietly renames "cash in a week" to something else leaves the person reading back a method they never
     * picked. Only words this product no longer uses are translated (CREDIT and DEFERRED from older builds).
     */
    private static String normaliseMode(String mode) {
        String m = mode == null ? "" : mode.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (m) {
            case "CASH" -> "CASH";
            case "CASH_IN_A_WEEK", "CREDIT_WEEK" -> "CASH_IN_A_WEEK";
            case "CREDIT" -> "CREDIT_WEEK";                 // an older build's word, left as it was stored
            case "DEFERRED", "TAB" -> "DEFERRED";
            default -> throw new IllegalArgumentException("Invalid payment mode: " + mode + " (use CASH, CASH_IN_A_WEEK or DEFERRED)");
        };
    }

    /** Cash the counter takes at the end of the week: the only mode a collection applies to. */
    private static boolean weekCash(String mode) {
        return "CASH_IN_A_WEEK".equals(mode) || "CREDIT_WEEK".equals(mode);
    }

    private UUID actor(){return UUID.fromString(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getName());}

    // ---- buffet operators: one person, one buffet

    record OperatorRequest(@NotNull UUID vendorId) {}

    /** The vendor whose buffet this person runs, or null when no buffet has been assigned to them. */
    private UUID myBuffetVendor(UUID tenant) {
        return db.query("select o.vendor_id from buffet_operators o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id where o.tenant_id=? and e.user_id=?",
            (rs,n)->rs.getObject(1,UUID.class),tenant,actor()).stream().findFirst().orElse(null);
    }

    /** Undoing a handover is for the company's administrators: it moves money that was already collected. */
    private boolean canUndoDelivered() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_COMPANY_ADMIN".equals(a.getAuthority()) || "ROLE_SUPER_ADMIN".equals(a.getAuthority()));
    }

    private boolean isOperator() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> "ROLE_BUFFET_OPERATOR".equals(a.getAuthority()));
    }

    /** An operator may only touch their own vendor's buffet; anyone else holding management rights is not restricted here. */
    private void requireOwnBuffet(UUID tenant, UUID sessionId) {
        if (!isOperator()) return;
        UUID vendor = myBuffetVendor(tenant);
        Integer own = vendor == null ? 0 : db.queryForObject("select count(*) from buffet_sessions where tenant_id=? and id=? and vendor_id=?",
            Integer.class, tenant, sessionId, vendor);
        if (own == null || own == 0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "This buffet is not yours");
    }

    /** Which buffet an operator runs. The administrator decides; the operator never assigns themselves. */
    @PutMapping("/operators/{employeeId}") @ResponseStatus(HttpStatus.NO_CONTENT) @PreAuthorize("hasRole('COMPANY_ADMIN')")
    void assignOperator(@PathVariable UUID employeeId,@Valid @RequestBody OperatorRequest r) {
        UUID tenant = TenantContext.require();
        Integer employee = db.queryForObject("select count(*) from company.employees e where e.tenant_id=? and e.id=?", Integer.class, tenant, employeeId);
        if (employee == null || employee == 0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "Employee not found");
        Integer hasRole = db.queryForObject("select count(*) from company.employees e join identity.user_roles ur on ur.user_id=e.user_id where e.tenant_id=? and e.id=? and ur.role='BUFFET_OPERATOR'",
            Integer.class, tenant, employeeId);
        if (hasRole == null || hasRole == 0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT, "Give this employee the BUFFET_OPERATOR role first");
        if (db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and id=?", Integer.class, tenant, r.vendorId()) == 0)
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "Vendor not found");
        db.update("insert into buffet_operators(tenant_id,employee_id,vendor_id) values(?,?,?) on conflict (tenant_id,employee_id) do update set vendor_id=excluded.vendor_id",
            tenant, employeeId, r.vendorId());
        audit.record(actor(), "BUFFET_OPERATOR_ASSIGNED", "EMPLOYEE", employeeId.toString(), "{\"vendorId\":\"" + r.vendorId() + "\"}");
    }
}
