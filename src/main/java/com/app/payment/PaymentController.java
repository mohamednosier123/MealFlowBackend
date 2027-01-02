package com.app.payment;

import com.app.ledger.LedgerApi;
import com.app.ledger.PaymentChannel;
import com.app.ledger.LedgerAccount;
import com.app.shared.Money;
import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/payments")
class PaymentController {
    private final JdbcTemplate db;
    private final com.app.audit.AuditService audit;
    private final LedgerApi ledger;
    private final PaymentGateways gateways;
    PaymentController(JdbcTemplate db,com.app.audit.AuditService audit,LedgerApi ledger,PaymentGateways gateways){this.db=db;this.audit=audit;this.ledger=ledger;this.gateways=gateways;}

    record CreatePayment(@NotBlank @Pattern(regexp="(?i)CARD|FAWRY|INSTAPAY|PAYROLL|CASH") String provider,
        @NotNull @DecimalMin("0.01") @Digits(integer=12,fraction=2) BigDecimal amount,@NotBlank @Size(max=120) String idempotencyKey,@NotNull UUID orderId){}
    record ConfirmSettlement(@NotBlank @Size(max=180) String settlementReference){}
    record RefundRequest(@NotBlank @Size(max=500) String reason,@NotBlank @Size(max=180) String settlementReference){}
    record PaymentView(UUID id,String provider,String providerReference,BigDecimal amount,String currency,String status,
        String checkoutUrl,String failureReason,OffsetDateTime createdAt,OffsetDateTime settledAt,
        String refundReference,OffsetDateTime refundedAt,
        /** When the office boy said he had the cash in his hand, and who said it. Null means nobody has it yet. */
        OffsetDateTime cashCollectedAt,UUID cashCollectedBy){}
    record PayrollExportRow(UUID paymentId,String employeeEmail,String employeeName,UUID orderId,BigDecimal amount,OffsetDateTime createdAt){}

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    @org.springframework.transaction.annotation.Transactional
    PaymentView create(@Valid @RequestBody CreatePayment r){
        UUID tenant=TenantContext.require(),actor=actor(),employee=employeeId(tenant);
        var existing=db.query("select * from payment_intents where tenant_id=? and idempotency_key=? and employee_id=?",this::map,tenant,r.idempotencyKey(),employee);
        if(!existing.isEmpty()) return existing.get(0);
        var order=db.query("select employee_pays,payment_status,status from ordering.orders where tenant_id=? and employee_id=? and id=? for update",
            (rs,n)->new Object[]{rs.getBigDecimal(1),rs.getString(2),rs.getString(3)},tenant,employee,r.orderId());
        if(order.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Order not found");
        BigDecimal due=(BigDecimal)order.get(0)[0];
        String orderPaymentStatus=(String)order.get(0)[1];
        // A cancelled or refused order owes nothing: taking money for it left a payment waiting on a meal nobody will cook.
        String orderStatus=(String)order.get(0)[2];
        if("CANCELLED".equals(orderStatus)||"REJECTED".equals(orderStatus))
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
                "ORDER_CANCELLED: the order is "+orderStatus.toLowerCase(java.util.Locale.ROOT)+" and owes nothing");
        if("PAID".equals(orderPaymentStatus)) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Order is already paid");
        BigDecimal reserved=db.queryForObject("select coalesce(sum(amount),0) from payment_intents where tenant_id=? and order_id=? and status in ('PENDING_CASH_CONFIRMATION','PENDING_PAYROLL_EXPORT','PENDING_PROVIDER','PAID')",
            BigDecimal.class,tenant,r.orderId());
        if(r.amount().compareTo(due.subtract(reserved))>0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"Payment exceeds the remaining employee contribution");
        String provider=r.provider().toUpperCase(java.util.Locale.ROOT);
        String status=switch(provider){
            case "CASH" -> "PENDING_CASH_CONFIRMATION";
            case "PAYROLL" -> "PENDING_PAYROLL_EXPORT";
            default -> gateways.find(provider).isPresent() ? "PENDING_PROVIDER" : "REQUIRES_PROVIDER_CONFIGURATION";
        };
        String reason=List.of("CASH","PAYROLL").contains(provider)||gateways.find(provider).isPresent()?null:"Payment adapter is not configured";
        UUID id=UUID.randomUUID();
        int inserted=db.update("insert into payment_intents(id,tenant_id,employee_id,order_id,provider,idempotency_key,amount,status,failure_reason) values(?,?,?,?,?,?,?,?,?) on conflict(tenant_id,idempotency_key) do nothing",
            id,tenant,employee,r.orderId(),provider,r.idempotencyKey(),r.amount(),status,reason);
        if(inserted==0) {
            var replay=db.query("select * from payment_intents where tenant_id=? and idempotency_key=? and employee_id=?",this::map,tenant,r.idempotencyKey(),employee);
            if(replay.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Idempotency key is already used");
            return replay.get(0);
        }
        if("PENDING_PROVIDER".equals(status)) {
            var checkout=gateways.find(provider).orElseThrow().start(id,r.amount(),"EGP");
            db.update("update payment_intents set provider_reference=?,checkout_url=?,updated_at=now() where tenant_id=? and id=?",checkout.providerReference(),checkout.checkoutUrl(),tenant,id);
        }
        audit.record(actor,"PAYMENT_INTENT_CREATED","PAYMENT_INTENT",id.toString(),"{}");
        return get(id);
    }

    record PaymentBalance(UUID orderId,BigDecimal employeeContribution,BigDecimal reservedOrPaid,BigDecimal remaining){}
    record PendingPaymentView(UUID id,String provider,UUID orderId,String employeeName,String employeeEmail,BigDecimal amount,String status,OffsetDateTime createdAt,
        /** True when the office boy already has the cash: a refund on a cancelled order is only owed then. */
        boolean cashCollected){}
    @GetMapping("/orders/{orderId}/balance")
    PaymentBalance balance(@PathVariable UUID orderId){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        // An order the person does not own is not "not found": finance and an administrator may read it, and anybody
        // else is told they may not - a 404 told finance the order did not exist while the employee was looking at it.
        var row=db.query("select employee_id,employee_pays,status from ordering.orders where tenant_id=? and id=?",
            (rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getBigDecimal(2),rs.getString(3)},tenant,orderId).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"ORDER_NOT_FOUND"));
        if(!row[0].equals(employee) && !isFinance()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"FORBIDDEN");
        BigDecimal due=(BigDecimal)row[1];
        // A cancelled order owes nothing: the remaining balance is zero, whatever was reserved against it before.
        if("CANCELLED".equals(row[2])||"REJECTED".equals(row[2]))
            return new PaymentBalance(orderId,due,BigDecimal.ZERO,BigDecimal.ZERO);
        // The same reservations the payment itself counts, provider pending included: a balance that ignored the payment
        // in flight promised an amount the next press refused.
        BigDecimal reserved=db.queryForObject("select coalesce(sum(amount),0) from payment_intents where tenant_id=? and order_id=? and status in ('PENDING_CASH_CONFIRMATION','PENDING_PAYROLL_EXPORT','PENDING_PROVIDER','PAID')",
            BigDecimal.class,tenant,orderId);
        return new PaymentBalance(orderId,due,reserved,due.subtract(reserved).max(BigDecimal.ZERO));
    }

    /**
     * The payments on one order, newest first: what was charged, and what came back. A refund carries the payment
     * provider's own reference, so the person reading the order sees where the money went back to; a refund the
     * provider left without a reference is said in words, never left as a blank line.
     */
    @GetMapping("/orders/{orderId}/payments")
    List<PaymentView> paymentsOfOrder(@PathVariable UUID orderId){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        var owner=db.query("select employee_id from ordering.orders where tenant_id=? and id=?",
            (rs,n)->rs.getObject(1,UUID.class),tenant,orderId).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"ORDER_NOT_FOUND"));
        if(!owner.equals(employee) && !isFinance()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"FORBIDDEN");
        return db.query("select * from payment_intents where tenant_id=? and order_id=? order by created_at desc",this::map,tenant,orderId);
    }

    /** The desks that settle money for somebody else: they read another person's order on purpose. */
    private static boolean isFinance(){
        var auth=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth!=null && auth.getAuthorities().stream().anyMatch(a ->
                java.util.Set.of("ROLE_FINANCE_ADMIN","ROLE_COMPANY_ADMIN","ROLE_SUPER_ADMIN").contains(a.getAuthority()));
    }

    @PostMapping("/orders/{orderId}/cancel-pending")
    @org.springframework.transaction.annotation.Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancelPending(@PathVariable UUID orderId){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        db.query("select id from ordering.orders where tenant_id=? and employee_id=? and id=? for update",
            (rs,n)->rs.getObject(1,UUID.class),tenant,employee,orderId).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Order not found"));
        // Every pending intent, the provider's included: the balance counts all of them as reserved, so a cancellation
        // that skipped one left the person unable to pay at all - the screen said nothing was left to pay and the
        // payment refused for exceeding it.
        int changed=db.update("update payment_intents set status='CANCELLED',updated_at=now() where tenant_id=? and employee_id=? and order_id=? and status in ('PENDING_CASH_CONFIRMATION','PENDING_PAYROLL_EXPORT','PENDING_PROVIDER','REQUIRES_PROVIDER_CONFIGURATION')",
            tenant,employee,orderId);
        if(changed>0) audit.record(actor(),"PENDING_PAYMENT_CANCELLED","ORDER",orderId.toString(),"{}");
    }

    @GetMapping("/{id}") PaymentView get(@PathVariable UUID id){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        // The money desk reads any payment in the company; anybody else reads only his own, and is told which it is.
        if (isFinance()) {
            return db.query("select * from payment_intents where tenant_id=? and id=?", this::map, tenant, id)
                    .stream().findFirst().orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND"));
        }
        return db.query("select * from payment_intents where tenant_id=? and id=? and employee_id=?",this::map,tenant,id,employee)
            .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND"));
    }

    @PostMapping("/{id}/confirm-settlement")
    @PreAuthorize("hasAnyRole('FINANCE_ADMIN','COMPANY_ADMIN')")
    @org.springframework.transaction.annotation.Transactional
    PaymentView confirmSettlement(@PathVariable UUID id,@Valid @RequestBody(required=false) ConfirmSettlement request){
        // A body that never arrived is not a body that would not read: the answer names what this call needs.
        if (request == null || request.settlementReference() == null || request.settlementReference().isBlank())
            throw new com.app.shared.DomainException("SETTLEMENT_REFERENCE_REQUIRED: send the provider's settlement reference in the body, "
                    + "{\"settlementReference\":\"...\"}");
        UUID tenant=TenantContext.require(),actor=actor();
        var rows=db.query("select employee_id,order_id,provider,amount,status from payment_intents where tenant_id=? and id=? for update",
            (rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getBigDecimal(4),rs.getString(5)},tenant,id);
        if(rows.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,
            "PAYMENT_NOT_FOUND: there is no payment with this id in this company");
        Object[] row=rows.get(0);
        UUID employee=(UUID)row[0],orderId=(UUID)row[1];String provider=(String)row[2];BigDecimal amount=(BigDecimal)row[3];String status=(String)row[4];
        if(!List.of("CASH","PAYROLL").contains(provider)) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"This provider requires a configured gateway webhook");
        db.query("select id from ordering.orders where tenant_id=? and id=? for update",(rs,n)->rs.getObject(1,UUID.class),tenant,orderId);
        String expected=provider.equals("CASH")?"PENDING_CASH_CONFIRMATION":"PENDING_PAYROLL_EXPORT";
        if(!expected.equals(status)) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Payment is not awaiting settlement confirmation");
        UUID collector=provider.equals("CASH")?employeeId(tenant):null;
        PostedResult posted=postLedger(tenant,employee,orderId,amount,provider,collector,actor,id);
        db.update("update payment_intents set status='PAID',provider_reference=?,ledger_transaction_id=?,settled_at=now(),settled_by=?,settled_collector_employee_id=?,updated_at=now() where tenant_id=? and id=?",
            request.settlementReference(),posted.transactionId(),actor,collector,tenant,id);
        BigDecimal settled=db.queryForObject("select coalesce(sum(amount),0) from payment_intents where tenant_id=? and order_id=? and status='PAID'",
            BigDecimal.class,tenant,orderId);
        BigDecimal due=db.queryForObject("select employee_pays from ordering.orders where tenant_id=? and id=?",BigDecimal.class,tenant,orderId);
        String paymentStatus=settled.compareTo(due)>=0?"PAID":"PARTIALLY_PAID";
        db.update("update ordering.orders set payment_status=?,version=version+1 where tenant_id=? and id=?",paymentStatus,tenant,orderId);
        audit.record(actor,"PAYMENT_SETTLED","PAYMENT_INTENT",id.toString(),"{\"provider\":\""+provider+"\"}");
        return db.query("select * from payment_intents where tenant_id=? and id=?",this::map,tenant,id).get(0);
    }

    @GetMapping("/pending")
    @PreAuthorize("hasAnyRole('FINANCE_ADMIN','COMPANY_ADMIN')")
    List<PendingPaymentView> pendingPayments(){
        // Three kinds of money are still moving, and the list has to tell them apart: cash waiting to be confirmed, a
        // salary deduction waiting for its export, a refund owed because the order was called off after the cash was
        // collected - and, next to the last one, an order cancelled before anybody collected anything, which owes nothing.
        return db.query("""
            select p.id,p.provider,p.order_id,e.full_name,e.email,p.amount,p.status,p.created_at,p.cash_collected_at
            from payment_intents p join company.employees e on e.id=p.employee_id and e.tenant_id=p.tenant_id
            where p.tenant_id=?
              and (p.status in ('PENDING_CASH_CONFIRMATION','PENDING_PAYROLL_EXPORT','REFUND_PENDING')
                   or (p.provider='CASH' and p.status='CANCELLED' and p.updated_at > now() - interval '7 days'))
            order by p.created_at
            """,(rs,n)->new PendingPaymentView(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,UUID.class),
                rs.getString(4),rs.getString(5),rs.getBigDecimal(6),rs.getString(7),rs.getObject(8,OffsetDateTime.class),
                rs.getObject(9,OffsetDateTime.class)!=null),TenantContext.require());
    }

    @GetMapping("/payroll/export.csv")
    @PreAuthorize("hasAnyRole('FINANCE_ADMIN','COMPANY_ADMIN')")
    ResponseEntity<byte[]> payrollExport(){
        List<String[]> rows=db.query("""
            select p.id,e.email,e.full_name,p.order_id,p.amount,p.created_at
            from payment_intents p join company.employees e on e.id=p.employee_id and e.tenant_id=p.tenant_id
            where p.tenant_id=? and p.provider='PAYROLL' and p.status='PENDING_PAYROLL_EXPORT'
            order by p.created_at
            """,(rs,n)->new String[]{rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6)},TenantContext.require());
        StringBuilder csv=new StringBuilder("payment_id,employee_email,employee_name,order_id,amount,currency,requested_at\n");
        for(String[] row:rows){
            for(int i=0;i<row.length;i++){if(i>0)csv.append(',');csv.append('"').append(row[i]==null?"":row[i].replace("\"","\"\"")).append('"');}
            csv.append(",EGP\n");
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=mealflow-payroll-deductions.csv")
            .contentType(new MediaType("text","csv",StandardCharsets.UTF_8)).body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** What the office boy still has to collect, and what he already took: his own short list, in his own words. */
    record CashToCollectView(UUID id,UUID orderId,String employeeName,BigDecimal amount,String status,
                             OffsetDateTime createdAt,OffsetDateTime cashCollectedAt){}

    /**
     * Who takes the cash decides who may say he has it: the driver carrying a restaurant order, or the restaurant itself
     * when the employee collects from the branch. The office boy is not in this list - restaurant orders are not his.
     */
    @GetMapping("/cash-queue")
    @PreAuthorize("hasAnyRole('DRIVER','VENDOR_MANAGER','COMPANY_ADMIN','FINANCE_ADMIN','SUPER_ADMIN')")
    List<CashToCollectView> cashQueue(org.springframework.security.core.Authentication auth){
        UUID tenant=TenantContext.require(),me=employeeId(tenant);
        boolean admin=auth.getAuthorities().stream().anyMatch(a->a.getAuthority().equals("ROLE_COMPANY_ADMIN")
            ||a.getAuthority().equals("ROLE_FINANCE_ADMIN")||a.getAuthority().equals("ROLE_SUPER_ADMIN"));
        String scope="";
        List<Object> args=new java.util.ArrayList<>();
        args.add(tenant);
        if(!admin){
            boolean driver=auth.getAuthorities().stream().anyMatch(a->a.getAuthority().equals("ROLE_DRIVER"));
            if(driver){
                scope=" and exists (select 1 from delivery_assignments a where a.tenant_id=p.tenant_id and a.order_id=p.order_id and a.driver_user_id=?) ";
                args.add(actor());
            } else {
                scope=" and exists (select 1 from vendor.vendor_managers vm where vm.tenant_id=p.tenant_id and vm.vendor_id=o.vendor_id and vm.employee_id=?) ";
                args.add(me);
            }
        }
        String sql="""
            select p.id,p.order_id,e.full_name,p.amount,p.status,p.created_at,p.cash_collected_at
            from payment_intents p
            join company.employees e on e.id=p.employee_id and e.tenant_id=p.tenant_id
            join ordering.orders o on o.id=p.order_id and o.tenant_id=p.tenant_id
            where p.tenant_id=? and p.provider='CASH'
              and (p.status='PENDING_CASH_CONFIRMATION'
                   or (p.status='REFUND_PENDING' and p.cash_collected_at is not null))
            """+scope+"""
            order by p.cash_collected_at nulls first, p.created_at
            """;
        return db.query(sql,(rs,n)->new CashToCollectView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),
                rs.getBigDecimal(4),rs.getString(5),rs.getObject(6,OffsetDateTime.class),rs.getObject(7,OffsetDateTime.class)),
                args.toArray());
    }

    /**
     * "I have the cash." The office boy presses it on the order he is delivering, and the order remembers who said it and
     * when. Pressing it twice is the same fact, so the second press answers with the payment as it stands.
     */
    @PostMapping("/{id}/cash-collected")
    @PreAuthorize("hasAnyRole('DRIVER','VENDOR_MANAGER','COMPANY_ADMIN','FINANCE_ADMIN','SUPER_ADMIN')")
    @org.springframework.transaction.annotation.Transactional
    PaymentView cashCollected(@PathVariable UUID id,org.springframework.security.core.Authentication auth){
        UUID tenant=TenantContext.require(),actor=actor();
        // The hand that takes the money says so, and nobody else: the driver carrying the order, the restaurant it comes
        // from, or an administrator clearing up after them.
        boolean admin=auth.getAuthorities().stream().anyMatch(a->a.getAuthority().equals("ROLE_COMPANY_ADMIN")
            ||a.getAuthority().equals("ROLE_FINANCE_ADMIN")||a.getAuthority().equals("ROLE_SUPER_ADMIN"));
        if(!admin){
            Integer allowed=db.queryForObject("""
                select count(*) from payment_intents p join ordering.orders o on o.id=p.order_id and o.tenant_id=p.tenant_id
                 where p.tenant_id=? and p.id=?
                   and (exists (select 1 from delivery_assignments a where a.tenant_id=p.tenant_id and a.order_id=p.order_id and a.driver_user_id=?)
                        or exists (select 1 from vendor.vendor_managers vm where vm.tenant_id=p.tenant_id and vm.vendor_id=o.vendor_id and vm.employee_id=?))
                """,Integer.class,tenant,id,actor(),employeeId(tenant));
            if(allowed==null||allowed==0)
                throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,
                    "NOT_YOUR_CASH: الكاش ده بيتقبض من اللي بيستلمه - السواق اللي على الطلب أو المطعم");
        }
        var rows=db.query("select provider,status,cash_collected_at from payment_intents where tenant_id=? and id=? for update",
            (rs,n)->new Object[]{rs.getString(1),rs.getString(2),rs.getObject(3,OffsetDateTime.class)},tenant,id);
        if(rows.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"PAYMENT_NOT_FOUND: مفيش دفعة بالرقم ده");
        Object[] row=rows.get(0);
        if(!"CASH".equals(row[0]))
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"NOT_CASH: الدفعة دي مش كاش");
        if(row[2]!=null) return byId(tenant,id);
        if(!"PENDING_CASH_CONFIRMATION".equals(row[1]))
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
                "NOT_WAITING_FOR_CASH: الدفعة دي اتقفلت خلاص ("+row[1]+")");
        db.update("update payment_intents set cash_collected_at=now(),cash_collected_by=?,updated_at=now() where tenant_id=? and id=?",actor,tenant,id);
        audit.record(actor,"CASH_COLLECTED","PAYMENT_INTENT",id.toString(),"{}");
        return byId(tenant,id);
    }

    @PostMapping("/{id}/refund") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','FINANCE_ADMIN')")
    @org.springframework.transaction.annotation.Transactional
    PaymentView refund(@PathVariable UUID id,@Valid @RequestBody(required=false) RefundRequest request){
        if (request == null || request.reason() == null || request.reason().isBlank()
                || request.settlementReference() == null || request.settlementReference().isBlank())
            throw new com.app.shared.DomainException("REFUND_BODY_REQUIRED: send the reason and the refund reference in the body, "
                    + "{\"reason\":\"...\",\"settlementReference\":\"...\"}");
        UUID tenant=TenantContext.require(),actor=actor();
        var rows=db.query("select employee_id,order_id,provider,amount,status,settled_collector_employee_id,provider_reference,ledger_transaction_id from payment_intents where tenant_id=? and id=? for update",
            (rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getBigDecimal(4),rs.getString(5),rs.getObject(6,UUID.class),rs.getString(7),rs.getObject(8,UUID.class)},tenant,id);
        if(rows.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        Object[] row=rows.get(0);
        UUID employee=(UUID)row[0],orderId=(UUID)row[1];String provider=(String)row[2];BigDecimal amount=(BigDecimal)row[3];String status=(String)row[4];UUID originalCollector=(UUID)row[5];
        // Money collected in cash for an order that was then cancelled: it never reached the ledger, so giving it back is a
        // hand-back between two people, recorded here - not a ledger reversal of a charge that was never posted.
        boolean handedBackInCash = "REFUND_PENDING".equals(status) && row[7] == null;
        if(!"PAID".equals(status) && !handedBackInCash)
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Only settled payments can be refunded");
        if (handedBackInCash) {
            db.update("update payment_intents set status='REFUNDED',refund_reason=?,refund_reference=?,refunded_at=now(),refunded_by=?,updated_at=now() where tenant_id=? and id=?",
                    request.reason(), request.settlementReference(), actor, tenant, id);
            audit.record(actor, "PAYMENT_REFUNDED", "PAYMENT_INTENT", id.toString(), "{\"cash\":\"handed back, never settled\"}");
            db.update("update ordering.orders set payment_status='UNPAID',version=version+1 where tenant_id=? and id=?", tenant, orderId);
            return db.query("select * from payment_intents where tenant_id=? and id=?",this::map,tenant,id).get(0);
        }
        db.query("select id from ordering.orders where tenant_id=? and id=? for update",(rs,n)->rs.getObject(1,UUID.class),tenant,orderId);
        LedgerAccount source;
        UUID holder=null;
        String providerRef=null;
        if(provider.equals("CASH")) {
            source=LedgerAccount.CASH_ON_HAND; holder=originalCollector;
            if(holder==null) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Original cash collector is missing");
        }
        else if(provider.equals("PAYROLL")) source=LedgerAccount.PAYMENT_CLEARING;
        else {
            var gateway=gateways.find(provider).orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_IMPLEMENTED,"This gateway requires its provider-specific refund adapter"));
            // The provider must accept the refund before any money is booked back, and its own reference is what a
            // reviewer looks for afterwards. Finance typing a reference was the only thing kept before this.
            providerRef=gateway.refund((String)row[6],amount);
            source=LedgerAccount.PAYMENT_CLEARING;
        }
        var payout=ledger.postRefundPayout(tenant,employee,orderId,Money.of(amount,Money.EGP),source,holder,actor,"payment-refund:"+id);
        // The provider's reference when it gives one, the one finance typed when it does not: a refund without a trace
        // is a refund nobody can reconcile.
        String reference = providerRef != null && !providerRef.isBlank() ? providerRef : request.settlementReference();
        db.update("update payment_intents set status='REFUNDED',refund_ledger_transaction_id=?,refund_reason=?,refund_reference=?,refunded_at=now(),refunded_by=?,updated_at=now() where tenant_id=? and id=?",
            payout.transactionId(),request.reason(),reference,actor,tenant,id);
        BigDecimal remaining=db.queryForObject("select coalesce(sum(amount),0) from payment_intents where tenant_id=? and order_id=? and status='PAID'",
            BigDecimal.class,tenant,orderId);
        BigDecimal due=db.queryForObject("select employee_pays from ordering.orders where tenant_id=? and id=?",BigDecimal.class,tenant,orderId);
        String paymentStatus=remaining.signum()==0?"UNPAID":remaining.compareTo(due)>=0?"PAID":"PARTIALLY_PAID";
        db.update("update ordering.orders set payment_status=?,version=version+1 where tenant_id=? and id=?",paymentStatus,tenant,orderId);
        audit.record(actor,"PAYMENT_REFUNDED","PAYMENT_INTENT",id.toString(),"{}");
        return db.query("select * from payment_intents where tenant_id=? and id=?",this::map,tenant,id).get(0);
    }

    private record PostedResult(UUID transactionId){}
    private PostedResult postLedger(UUID tenant,UUID employee,UUID order,BigDecimal amount,String provider,UUID collector,UUID actor,UUID paymentId){
        var posted=ledger.postPayment(tenant,employee,order,Money.of(amount,Money.EGP),
            provider.equals("CASH")?PaymentChannel.CASH:PaymentChannel.ONLINE,collector,actor,"payment:"+paymentId);
        return new PostedResult(posted.transactionId());
    }
    /** The payment as the company holds it, for the hand that took the money - not only for the person who owes it. */
    private PaymentView byId(UUID tenant,UUID id){
        return db.query("select * from payment_intents where tenant_id=? and id=?",this::map,tenant,id)
            .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"PAYMENT_NOT_FOUND"));
    }
    private PaymentView map(java.sql.ResultSet rs,int n)throws java.sql.SQLException{
        return new PaymentView(rs.getObject("id",UUID.class),rs.getString("provider"),rs.getString("provider_reference"),rs.getBigDecimal("amount"),
            rs.getString("currency"),rs.getString("status"),rs.getString("checkout_url"),rs.getString("failure_reason"),
            rs.getObject("created_at",OffsetDateTime.class),rs.getObject("settled_at",OffsetDateTime.class),
            rs.getString("refund_reference"),rs.getObject("refunded_at",OffsetDateTime.class),
            rs.getObject("cash_collected_at",OffsetDateTime.class),rs.getObject("cash_collected_by",UUID.class));
    }
    private UUID actor(){return UUID.fromString(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getName());}
    private UUID employeeId(UUID tenant){
        return db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",(rs,n)->rs.getObject(1,UUID.class),tenant,actor())
            .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"Employee profile required"));
    }
}
