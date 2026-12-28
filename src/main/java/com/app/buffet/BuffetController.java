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
    BuffetController(JdbcTemplate db, com.app.audit.AuditService audit,com.app.inventory.application.InventoryService inventory,
                     com.app.ledger.LedgerApi ledger) {
        this.db=db; this.audit=audit; this.inventory=inventory; this.ledger=ledger;
    }

    record CreateSession(@NotNull UUID vendorId,@NotBlank @Size(max=160) String name,@Size(max=1000) String description,
        @NotNull OffsetDateTime startsAt,@NotNull OffsetDateTime endsAt,@Positive int capacity) {}
    record SessionView(UUID id,UUID vendorId,String name,String description,OffsetDateTime startsAt,OffsetDateTime endsAt,int capacity,String status) {}
    record CreateItem(@NotBlank @Size(max=160) String name,@Size(max=1000) String description,
        @NotNull @DecimalMin("0.00") BigDecimal price,@PositiveOrZero int quantity,UUID stockItemId,
        @DecimalMin("0.0001") BigDecimal perPersonQuantity) {}
    record ItemView(UUID id,UUID sessionId,String name,String description,BigDecimal price,int quantity,boolean active,
        UUID stockItemId,BigDecimal perPersonQuantity) {}
    record ReserveRequest(@Positive int headCount,@NotBlank @Size(max=120) String idempotencyKey) {}
    record ReservationView(UUID id,UUID sessionId,int headCount,String status,OffsetDateTime createdAt,BigDecimal chargeAmount) {}
    record MyReservationView(UUID id,UUID sessionId,String sessionName,int headCount,String status,OffsetDateTime startsAt,OffsetDateTime endsAt,BigDecimal chargeAmount) {}
    record StatusRequest(@NotBlank String status) {}

    @GetMapping List<SessionView> list() {
        UUID tenant = TenantContext.require();
        UUID mine = isOperator() ? myBuffetVendor(tenant) : null;
        if (isOperator() && mine == null) return List.of();
        return db.query("select id,vendor_id,name,description,starts_at,ends_at,capacity,status from buffet_sessions where tenant_id=? and (?::uuid is null or vendor_id=?) order by starts_at desc",
            (rs,n)->session(rs),tenant,mine,mine);
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER','SUPER_ADMIN','BUFFET_OPERATOR')")
    SessionView create(@Valid @RequestBody CreateSession r) {
        if(!r.endsAt().isAfter(r.startsAt())) throw new IllegalArgumentException("Buffet end must be after start");
        UUID tenant=TenantContext.require();
        if(isOperator()&&!r.vendorId().equals(myBuffetVendor(tenant))) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"You can only run a buffet for your own vendor");
        if(db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and id=?",Integer.class,tenant,r.vendorId())==0)
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Vendor not found");
        UUID id=UUID.randomUUID();
        db.update("insert into buffet_sessions(id,tenant_id,vendor_id,name,description,starts_at,ends_at,capacity) values(?,?,?,?,?,?,?,?)",
            id,tenant,r.vendorId(),r.name().trim(),r.description(),r.startsAt(),r.endsAt(),r.capacity());
        audit.record(actor(), "BUFFET_CREATED","BUFFET_SESSION",id.toString(),"{}");
        return get(id);
    }
    @GetMapping("/{id}") SessionView get(@PathVariable UUID id) {
        return db.query("select id,vendor_id,name,description,starts_at,ends_at,capacity,status from buffet_sessions where tenant_id=? and id=?",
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
        if(r.stockItemId()!=null){
            if(r.perPersonQuantity()==null||r.perPersonQuantity().signum()<=0) throw new IllegalArgumentException("Per-person stock quantity is required when linking inventory");
            Integer stockExists=db.queryForObject("select count(*) from inventory.stock_items where tenant_id=? and vendor_id=? and id=? and active=true",
                Integer.class,tenant,session.vendorId(),r.stockItemId());
            if(stockExists==null||stockExists==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Stock item does not belong to this buffet vendor");
        }else if(r.perPersonQuantity()!=null) throw new IllegalArgumentException("Stock item is required when setting per-person stock quantity");
        db.update("insert into buffet_items(id,tenant_id,session_id,name,description,price,quantity,stock_item_id,per_person_quantity) values(?,?,?,?,?,?,?,?,?)",
            item,tenant,id,r.name().trim(),r.description(),r.price(),r.quantity(),r.stockItemId(),r.perPersonQuantity());
        return items(id).stream().filter(x->x.id().equals(item)).findFirst().orElseThrow();
    }
    @GetMapping("/{id}/items") List<ItemView> items(@PathVariable UUID id) {
        UUID tenant=TenantContext.require(); get(id);
        return db.query("select id,session_id,name,description,price,quantity,active,stock_item_id,per_person_quantity from buffet_items where tenant_id=? and session_id=? order by name",
            (rs,n)->new ItemView(rs.getObject("id",UUID.class),rs.getObject("session_id",UUID.class),rs.getString("name"),
                rs.getString("description"),rs.getBigDecimal("price"),rs.getInt("quantity"),rs.getBoolean("active"),
                rs.getObject("stock_item_id",UUID.class),rs.getBigDecimal("per_person_quantity")),tenant,id);
    }
    @PostMapping("/{id}/reserve") @ResponseStatus(HttpStatus.CREATED) @Transactional
    ReservationView reserve(@PathVariable UUID id,@Valid @RequestBody ReserveRequest r) {
        UUID tenant=TenantContext.require(), user=actor();
        UUID employee=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,user).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"Employee profile required"));
        var previous=db.query("select id,session_id,employee_id,head_count,status,created_at,charge_amount from buffet_reservations where tenant_id=? and idempotency_key=?",
            (rs,n)->new Object[]{rs.getObject("id",UUID.class),rs.getObject("session_id",UUID.class),rs.getObject("employee_id",UUID.class),
                rs.getInt("head_count"),rs.getString("status"),rs.getObject("created_at",OffsetDateTime.class),rs.getBigDecimal("charge_amount")},tenant,r.idempotencyKey());
        if(!previous.isEmpty()) {
            Object[] x=previous.get(0);
            if(!employee.equals(x[2]) || !id.equals(x[1]) || ((Integer)x[3])!=r.headCount()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Idempotency key already used for a different reservation");
            return new ReservationView((UUID)x[0],(UUID)x[1],(Integer)x[3],(String)x[4],(OffsetDateTime)x[5],(BigDecimal)x[6]);
        }
        Integer capacity=db.query("select capacity from buffet_sessions where tenant_id=? and id=? and status='OPEN' and ends_at>now() for update",
            (rs,n)->rs.getInt(1),tenant,id).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet is unavailable"));
        Integer booked=db.queryForObject("select coalesce(sum(head_count),0) from buffet_reservations where tenant_id=? and session_id=? and status='CONFIRMED'",Integer.class,tenant,id);
        if(booked+r.headCount()>capacity) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet capacity exceeded");
        // Reserve the configured buffet-item quantities as well as the shared inventory ingredients.
        // Rows are locked so concurrent reservations cannot oversell the same buffet item.
        List<Object[]> buffetItems=db.query("select id,quantity from buffet_items where tenant_id=? and session_id=? and active=true order by id for update",
            (rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getInt(2)},tenant,id);
        for(Object[] buffetItem:buffetItems) {
            if((Integer)buffetItem[1] < r.headCount())
                throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet item quantity is insufficient");
        }
        // Price every active buffet item once per attendee. The server calculates the amount; clients never submit it.
        BigDecimal charge=db.queryForObject("select coalesce(sum(price),0) from buffet_items where tenant_id=? and session_id=? and active=true",
            BigDecimal.class,tenant,id).multiply(BigDecimal.valueOf(r.headCount())).setScale(2,java.math.RoundingMode.HALF_EVEN);
        UUID rid=UUID.randomUUID();
        db.update("insert into buffet_reservations(id,tenant_id,session_id,employee_id,head_count,idempotency_key,charge_amount) values(?,?,?,?,?,?,?)",
            rid,tenant,id,employee,r.headCount(),r.idempotencyKey(),charge);
        for(Object[] buffetItem:buffetItems) {
            UUID buffetItemId=(UUID)buffetItem[0];
            db.update("update buffet_items set quantity=quantity-? where tenant_id=? and id=?",r.headCount(),tenant,buffetItemId);
            db.update("insert into buffet_reservation_items(id,tenant_id,reservation_id,buffet_item_id,quantity) values(?,?,?,?,?)",
                UUID.randomUUID(),tenant,rid,buffetItemId,r.headCount());
        }
        UUID chargeTx=null;
        if(charge.signum()>0){
            var posted=ledger.postBuffetCharge(tenant,employee,id,com.app.shared.Money.of(charge,com.app.shared.Money.EGP),user,"buffet-reservation:"+rid);
            chargeTx=posted.transactionId();
            db.update("update buffet_reservations set charge_transaction_id=? where tenant_id=? and id=?",chargeTx,tenant,rid);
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
        return new ReservationView(rid,id,r.headCount(),"CONFIRMED",OffsetDateTime.now(),charge);
    }


    @GetMapping("/me/buffet-reservations")
    List<MyReservationView> myReservations(){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        return db.query("""
            select r.id,r.session_id,s.name,r.head_count,r.status,s.starts_at,s.ends_at,r.charge_amount
            from buffet_reservations r join buffet_sessions s on s.id=r.session_id and s.tenant_id=r.tenant_id
            where r.tenant_id=? and r.employee_id=? order by r.created_at desc
            """,(rs,n)->new MyReservationView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),
                rs.getInt(4),rs.getString(5),rs.getObject(6,OffsetDateTime.class),rs.getObject(7,OffsetDateTime.class),rs.getBigDecimal(8)),tenant,employee);
    }

    @PostMapping("/{sessionId}/reservations/{reservationId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void cancelReservation(@PathVariable UUID sessionId,@PathVariable UUID reservationId){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        var rows=db.query("""
            select r.inventory_reservation_id,r.status,s.ends_at,r.charge_transaction_id from buffet_reservations r
            join buffet_sessions s on s.id=r.session_id and s.tenant_id=r.tenant_id
            where r.tenant_id=? and r.session_id=? and r.id=? and r.employee_id=? for update of r
            """,(rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,OffsetDateTime.class),rs.getObject(4,UUID.class)},tenant,sessionId,reservationId,employee);
        if(rows.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        Object[] row=rows.get(0);
        if(!"CONFIRMED".equals(row[1])) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Reservation is not cancellable");
        if(!((OffsetDateTime)row[2]).isAfter(OffsetDateTime.now())) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Buffet has already ended");
        UUID inventoryId=(UUID)row[0];
        if(inventoryId!=null) inventory.release(tenant,inventoryId);
        restoreBuffetItemQuantities(tenant,reservationId);
        UUID chargeTx=(UUID)row[3];
        if(chargeTx!=null) ledger.reverse(tenant,chargeTx,com.app.ledger.TransactionType.CANCELLATION_ADJUSTMENT,actor(),"buffet-cancel:"+reservationId);
        db.update("update buffet_reservations set status='CANCELLED' where tenant_id=? and id=?",tenant,reservationId);
        audit.record(actor(),"BUFFET_RESERVATION_CANCELLED","BUFFET_RESERVATION",reservationId.toString(),"{}");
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
        return new SessionView(rs.getObject("id",UUID.class),rs.getObject("vendor_id",UUID.class),rs.getString("name"),rs.getString("description"),
            rs.getObject("starts_at",OffsetDateTime.class),rs.getObject("ends_at",OffsetDateTime.class),rs.getInt("capacity"),rs.getString("status"));
    }
    private UUID actor(){return UUID.fromString(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getName());}

    // ---- buffet operators: one person, one buffet

    record OperatorRequest(@NotNull UUID vendorId) {}

    /** The vendor whose buffet this person runs, or null when no buffet has been assigned to them. */
    private UUID myBuffetVendor(UUID tenant) {
        return db.query("select o.vendor_id from buffet_operators o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id where o.tenant_id=? and e.user_id=?",
            (rs,n)->rs.getObject(1,UUID.class),tenant,actor()).stream().findFirst().orElse(null);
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
