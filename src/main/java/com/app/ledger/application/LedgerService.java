package com.app.ledger.application;

import com.app.costallocation.AllocationResult;
import com.app.ledger.AllowancePolicy;
import com.app.ledger.LedgerAccount;
import com.app.ledger.LedgerApi;
import com.app.ledger.LedgerEntryView;
import com.app.ledger.OwedBreakdown;
import com.app.ledger.PaymentChannel;
import com.app.ledger.PostedTransaction;
import com.app.ledger.RemainingAllowance;
import com.app.ledger.TransactionType;
import com.app.ledger.WalletView;
import com.app.ledger.domain.AllowanceCalculator;
import com.app.ledger.domain.AllowanceRepository;
import com.app.ledger.domain.LedgerRepository;
import com.app.ledger.domain.LedgerTransaction;
import com.app.ledger.domain.Postings;
import com.app.ledger.domain.WalletCalculator;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.shared.NotFoundException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One transaction per posting. Replaying an idempotency key returns the original and writes nothing. */
@Service
@Transactional
class LedgerService implements LedgerApi {

    private final LedgerRepository ledger;
    private final AllowanceRepository allowances;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    LedgerService(LedgerRepository ledger, AllowanceRepository allowances, org.springframework.jdbc.core.JdbcTemplate db) {
        this.ledger = ledger;
        this.allowances = allowances;
        this.db = db;
    }

    @Override
    public PostedTransaction postOrderCharge(UUID tenantId, UUID orderId, AllocationResult allocation, boolean cash, UUID actorId, String key) {
        return post(tenantId, key, () -> Postings.orderCharge(tenantId, orderId, allocation, cash, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postGroupOrderCharge(UUID tenantId, UUID groupOrderId, UUID organizerId, com.app.shared.Money total,
                                                 java.util.Map<UUID, com.app.shared.Money> cashByMember,
                                                 java.util.Map<UUID, com.app.shared.Money> allowanceByMember, boolean cash, UUID actorId, String key) {
        return post(tenantId, key, () -> com.app.ledger.domain.Postings.groupOrderCharge(tenantId, groupOrderId, organizerId, total,
                cashByMember, allowanceByMember, cash, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postOrganizerReceivable(UUID tenantId, UUID groupOrderId, UUID organizerId,
                                                    java.util.Map<UUID, com.app.shared.Money> allowanceByMember, UUID actorId, String key) {
        return post(tenantId, key, () -> com.app.ledger.domain.Postings.organizerReceivable(tenantId, groupOrderId, organizerId,
                allowanceByMember, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postBuffetReservationCharge(UUID tenantId, UUID reservationId, AllocationResult allocation, boolean cash, UUID actorId, String key) {
        return post(tenantId, key, () -> Postings.buffetReservationCharge(tenantId, reservationId, allocation, cash, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postBuffetCharge(UUID tenantId, UUID employeeId, UUID buffetSessionId, Money amount,
                                               UUID actorId, String key) {
        return post(tenantId, key, () -> Postings.buffetCharge(tenantId, employeeId, buffetSessionId, amount, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postPayment(UUID tenantId, UUID employeeId, UUID orderId, Money amount, PaymentChannel channel,
                                         UUID collectorEmployeeId, UUID actorId, String key) {
        return post(tenantId, key, () -> Postings.payment(tenantId, employeeId, orderId, amount, channel, collectorEmployeeId, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postVendorSettlement(UUID tenantId, UUID orderId, Money amount, LedgerAccount source,
                                                  UUID holderEmployeeId, UUID actorId, String key) {
        return post(tenantId, key, () -> Postings.vendorSettlement(tenantId, orderId, amount, source, holderEmployeeId, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postCateringExpense(UUID tenantId, UUID eventId, Money amount, UUID actorId, String key) {
        return post(tenantId, key, () -> Postings.cateringExpense(tenantId, eventId, amount, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postRefundPayout(UUID tenantId, UUID employeeId, UUID orderId, Money amount, LedgerAccount source,
                                              UUID holderEmployeeId, UUID actorId, String key) {
        return post(tenantId, key, () -> Postings.refundPayout(tenantId, employeeId, orderId, amount, source, holderEmployeeId, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction reverse(UUID tenantId, UUID transactionId, TransactionType reason, UUID actorId, String key) {
        return post(tenantId, key, () -> {
            LedgerTransaction original = ledger.findById(tenantId, transactionId).orElseThrow(() -> new NotFoundException("Transaction not found"));
            if (original.reversesTransactionId() != null) throw new DomainException("A reversal cannot be reversed; post a correction instead");
            if (ledger.isReversed(tenantId, transactionId)) throw new ConflictException("Transaction was already reversed");
            return Postings.reversal(original, reason, actorId, key, Instant.now());
        });
    }

    @Override
    @Transactional(readOnly = true)
    public WalletView wallet(UUID tenantId, UUID employeeId, ZonedDateTime at) {
        var entries = ledger.findEmployeeEntries(tenantId, employeeId);
        // The four wallet figures are read straight off the entries, and a reversal is read as what it reverses: a
        // cancelled charge takes money off the account, while a reversal of a payment gives back money that was paid.
        // Reading every CANCELLATION_ADJUSTMENT as spending made a refunded payment look like fresh spending.
        record Totals(Money spending, Money paid, Money outstanding, Money company) {}
        Totals w = db.query("""
                select coalesce(sum(case when role='SPEND' then amount else 0 end),0),
                       coalesce(sum(case when role='PAID' then -amount else 0 end),0),
                       coalesce(sum(amount),0),
                       coalesce((select sum(s.amount) from ledger.ledger_entries s
                                  where s.tenant_id=? and s.employee_id=? and s.account='COMPANY_SUBSIDY_EXPENSE'),0)
                  from (""" + ENTRY_ROLE + """
                       ) x
                """, (rs, n) -> new Totals(Money.of(rs.getBigDecimal(1), Money.EGP), Money.of(rs.getBigDecimal(2), Money.EGP),
                        Money.of(rs.getBigDecimal(3), Money.EGP), Money.of(rs.getBigDecimal(4), Money.EGP)),
                tenantId, employeeId, tenantId, employeeId).stream().findFirst()
                .orElse(new Totals(Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP)));
        AllowancePolicy policy = policyFor(tenantId, employeeId);
        RemainingAllowance remaining = AllowanceCalculator.remaining(policy, entries, at);
        // What the one number is made of: food orders, buffet reservations, and the members' shares of group orders.
        // Every receivable entry lands in exactly one bucket, and the four buckets are the whole account: charges by the
        // thing they were for, and payments or reversals by the bucket of what they settle. Summing only the charges left
        // the payments out of every number on the screen, so the buckets did not add up to what the person owed.
        record Split(Money charged, Money settled, Money orders, Money buffet, Money group, Money other, Money ordersTotal, Money ordersPaidCash) {
            Money outstanding() { return orders.plus(buffet).plus(group).plus(other); }
        }
        Split split = db.query("""
                with classified as (
                    select en.amount,
                           (""" + IS_PAYMENT + """
                           ) as is_payment,
                           (""" + BUCKET_CASE + """
                           ) as bucket
                      from ledger.ledger_entries en
                     where en.tenant_id=? and en.employee_id=? and en.account='EMPLOYEE_RECEIVABLE'
                )
                select
                  coalesce(sum(amount) filter (where amount > 0),0),
                  coalesce(-sum(amount) filter (where amount < 0),0),
                  coalesce(sum(amount) filter (where bucket='ORDERS'),0),
                  coalesce(sum(amount) filter (where bucket='BUFFET'),0),
                  coalesce(sum(amount) filter (where bucket='GROUP'),0),
                  coalesce(sum(amount) filter (where bucket='OTHER'),0),
                  coalesce(sum(amount) filter (where bucket='ORDERS' and not is_payment),0),
                  coalesce(-sum(amount) filter (where bucket='ORDERS' and is_payment),0)
                from classified
                """,(rs,n)->new Split(Money.of(rs.getBigDecimal(1),Money.EGP),Money.of(rs.getBigDecimal(2),Money.EGP),
                    Money.of(rs.getBigDecimal(3),Money.EGP),Money.of(rs.getBigDecimal(4),Money.EGP),Money.of(rs.getBigDecimal(5),Money.EGP),
                    Money.of(rs.getBigDecimal(6),Money.EGP),Money.of(rs.getBigDecimal(7),Money.EGP),Money.of(rs.getBigDecimal(8),Money.EGP)),
                tenantId, employeeId).stream().findFirst()
                .orElse(new Split(Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP),
                        Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP)));
        // The office boy keeps his own ledger, so his part is asked for on its own and added as its own component: the
        // company tab plus what the person still owes him, and the money already handed to him.
        record Office(Money owed, Money paid) {}
        Office office = db.query("""
                select coalesce((select sum(l.amount) from office.ledger_entries l where l.tenant_id=? and l.employee_id=?),0)
                     + coalesce((select sum(c.amount) from office.provider_credit c where c.tenant_id=? and c.employee_id=? and c.status='DUE'),0),
                       coalesce(-(select sum(l.amount) from office.ledger_entries l where l.tenant_id=? and l.employee_id=? and l.amount < 0),0)
                     + coalesce((select sum(c.amount) from office.provider_credit c where c.tenant_id=? and c.employee_id=? and c.status='PAID'),0)
                """, (rs, n) -> new Office(Money.of(rs.getBigDecimal(1), Money.EGP), Money.of(rs.getBigDecimal(2), Money.EGP)),
                tenantId, employeeId, tenantId, employeeId, tenantId, employeeId, tenantId, employeeId).stream().findFirst()
                .orElse(new Office(Money.zero(Money.EGP), Money.zero(Money.EGP)));
        Money officeSpending = office.owed().plus(office.paid());
        // The one number and its parts come from the same pass, so the wallet can never show a total its own breakdown
        // does not add up to: every bucket plus the office, and spending minus paid equal to the whole.
        return new WalletView(w.spending().plus(officeSpending), w.paid().plus(office.paid()), w.outstanding().plus(office.owed()), w.company(),
                policy == null ? null : policy.monthlyAmount(), remaining.monthly(), remaining.daily(),
                split.orders(), split.buffet(), split.group(), split.settled(), split.ordersTotal(), split.ordersPaidCash(),
                split.other(), office.owed());
    }

    /**
     * What an entry on the employee's account actually is: spending, or money received. A charge is spending; the cash leg
     * of a cash charge is money received in the same breath; a reversal counts as the entry it reverses, so cancelling a
     * charge takes the spending back instead of looking like a payment. Written once: spending minus paid is the balance,
     * for every account, and a cancellation lands back exactly where the account was before the order.
     */
    private static final String ENTRY_ROLE = """
                select e.amount,
                       case
                         when e.transaction_type <> 'CANCELLATION_ADJUSTMENT' then
                           case
                             when e.transaction_type in ('ORDER_CHARGE','BUFFET_CHARGE','CORRECTION') then
                               case when e.amount > 0 then 'SPEND' else 'PAID' end
                             when e.transaction_type in ('EMPLOYEE_PAYMENT','CASH_COLLECTION','REFUND') then 'PAID'
                             else 'OTHER'
                           end
                         else
                           case
                             when o.transaction_type in ('ORDER_CHARGE','BUFFET_CHARGE','CORRECTION') then
                               case when o.amount > 0 then 'SPEND' else 'PAID' end
                             when o.transaction_type in ('EMPLOYEE_PAYMENT','CASH_COLLECTION','REFUND') then 'PAID'
                             else 'OTHER'
                           end
                       end as role
                  from ledger.ledger_entries e
                  left join ledger.ledger_transactions t on t.id = e.transaction_id
                  left join ledger.ledger_entries o
                         on o.transaction_id = t.reverses_transaction_id
                        and o.account = e.account
                        and o.employee_id is not distinct from e.employee_id
                        and o.amount = -e.amount
                 where e.tenant_id = ? and e.employee_id = ? and e.account = 'EMPLOYEE_RECEIVABLE'
            """;

    /**
     * How a receivable entry is filed: by the thing it was for, and a reversal by the thing its original was for. Written
     * once, used by the wallet and by the unified report, so the two cannot drift apart.
     */
    /**
     * Whether a receivable entry is money handed over (a payment or its refund) rather than spending (a charge or its
     * cancellation). The cash leg of a cash charge is money handed over; a reversal counts as what it reverses.
     */
    private static final String IS_PAYMENT = """
                           case
                             when en.transaction_type in ('EMPLOYEE_PAYMENT','CASH_COLLECTION','REFUND') then true
                             when en.transaction_type in ('ORDER_CHARGE','BUFFET_CHARGE','CORRECTION') then en.amount < 0
                             when en.transaction_type='CANCELLATION_ADJUSTMENT' then exists (
                                 select 1 from ledger.ledger_transactions t
                                   join ledger.ledger_entries orig on orig.transaction_id=t.reverses_transaction_id
                                  where t.id=en.transaction_id and orig.account=en.account
                                    and orig.employee_id is not distinct from en.employee_id and orig.amount=-en.amount
                                    and (orig.transaction_type in ('EMPLOYEE_PAYMENT','CASH_COLLECTION','REFUND') or orig.amount < 0))
                             else false
                           end
            """;

    private static final String BUCKET_CASE = """
                           case
                             when en.transaction_type='CANCELLATION_ADJUSTMENT' then coalesce(
                                 (select case
                                           when exists (select 1 from ordering.group_orders g where g.id=orig.order_id and g.tenant_id=en.tenant_id) then 'GROUP'
                                           when exists (select 1 from buffet_reservations r where r.id=orig.order_id and r.tenant_id=en.tenant_id) then 'BUFFET'
                                           when exists (select 1 from ordering.orders o where o.id=orig.order_id and o.tenant_id=en.tenant_id) then 'ORDERS'
                                           else 'OTHER' end
                                    from ledger.ledger_transactions t
                                    join ledger.ledger_entries orig on orig.transaction_id=t.reverses_transaction_id
                                   where t.id=en.transaction_id and orig.order_id = en.order_id
                                   limit 1), 'OTHER')
                             when en.transaction_type='BUFFET_CHARGE' then 'BUFFET'
                             when exists (select 1 from buffet_reservations r where r.id=en.order_id and r.tenant_id=en.tenant_id) then 'BUFFET'
                             when exists (select 1 from ordering.group_orders g where g.id=en.order_id and g.tenant_id=en.tenant_id) then 'GROUP'
                             when exists (select 1 from ordering.orders o where o.id=en.order_id and o.tenant_id=en.tenant_id) then 'ORDERS'
                             else 'OTHER'
                           end
            """;

    @Override
    @Transactional(readOnly = true)
    public java.util.Map<UUID, OwedBreakdown> owedByEmployee(UUID tenantId, java.time.Instant from, java.time.Instant to) {
        java.util.Map<UUID, OwedBreakdown> out = new java.util.HashMap<>();
        // Postgres cannot infer a type for an Instant parameter; a timestamp is what the column is.
        java.sql.Timestamp fromTs = from == null ? null : java.sql.Timestamp.from(from);
        java.sql.Timestamp toTs = to == null ? null : java.sql.Timestamp.from(to);
        db.query("""
                with classified as (
                    select en.employee_id, en.amount, (""" + BUCKET_CASE + """
                           ) as bucket
                      from ledger.ledger_entries en
                     where en.tenant_id=? and en.account='EMPLOYEE_RECEIVABLE'
                       and (?::timestamptz is null or en.created_at >= ?::timestamptz)
                       and (?::timestamptz is null or en.created_at < ?::timestamptz)
                )
                select employee_id,
                       coalesce(sum(amount) filter (where bucket='ORDERS'),0),
                       coalesce(sum(amount) filter (where bucket='BUFFET'),0),
                       coalesce(sum(amount) filter (where bucket='GROUP'),0),
                       coalesce(sum(amount) filter (where bucket='OTHER'),0)
                  from classified
                 group by 1
                """, (rs, n) -> out.put(rs.getObject(1, UUID.class), new com.app.ledger.OwedBreakdown(
                        rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5))),
                tenantId, fromTs, fromTs, toTs, toTs);
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public List<LedgerEntryView> history(UUID tenantId, UUID employeeId, int page, int size) {
        return ledger.findEmployeeHistory(tenantId, employeeId, page, size).stream()
                .map(e -> new LedgerEntryView(e.transactionId(), e.transactionType(), e.account(), e.orderId(), e.amount(), e.memo(), e.createdAt()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public RemainingAllowance remainingAllowance(UUID tenantId, UUID employeeId, ZonedDateTime at) {
        return AllowanceCalculator.remaining(policyFor(tenantId, employeeId), ledger.findEmployeeEntries(tenantId, employeeId), at);
    }

    @Override
    public AllowancePolicy setAllowance(UUID tenantId, AllowancePolicy policy) {
        return allowances.save(tenantId, policy);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AllowancePolicy> companyAllowance(UUID tenantId) {
        return allowances.findCompanyDefault(tenantId);
    }

    private PostedTransaction post(UUID tenantId, String key, Supplier<LedgerTransaction> build) {
        Optional<LedgerTransaction> existing = ledger.findByIdempotencyKey(tenantId, key);
        if (existing.isPresent()) return new PostedTransaction(existing.get().id(), true);
        return new PostedTransaction(ledger.save(build.get()).id(), false);
    }

    private AllowancePolicy policyFor(UUID tenantId, UUID employeeId) {
        return allowances.findForEmployee(tenantId, employeeId).or(() -> allowances.findCompanyDefault(tenantId)).orElse(null);
    }
}
