package com.app.ledger.application;

import com.app.costallocation.AllocationResult;
import com.app.ledger.AllowancePolicy;
import com.app.ledger.LedgerAccount;
import com.app.ledger.LedgerApi;
import com.app.ledger.LedgerEntryView;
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
                select coalesce(sum(case when e.account='EMPLOYEE_RECEIVABLE' then e.amount else 0 end),0),
                       coalesce(sum(case when e.account='EMPLOYEE_RECEIVABLE'
                                          and (e.transaction_type in ('ORDER_CHARGE','BUFFET_CHARGE','CORRECTION')
                                               or (e.transaction_type='CANCELLATION_ADJUSTMENT'
                                                   and coalesce(orig.type::text,'') in ('ORDER_CHARGE','BUFFET_CHARGE','CORRECTION')))
                                         then e.amount else 0 end),0),
                       coalesce(sum(case when e.account='EMPLOYEE_RECEIVABLE'
                                          and (e.transaction_type in ('EMPLOYEE_PAYMENT','CASH_COLLECTION','REFUND')
                                               or (e.transaction_type='CANCELLATION_ADJUSTMENT'
                                                   and coalesce(orig.type::text,'') in ('EMPLOYEE_PAYMENT','CASH_COLLECTION','REFUND')))
                                         then -e.amount else 0 end),0),
                       coalesce(sum(case when e.account='COMPANY_SUBSIDY_EXPENSE'
                                          and (e.transaction_type in ('ORDER_CHARGE','BUFFET_CHARGE','CORRECTION')
                                               or (e.transaction_type='CANCELLATION_ADJUSTMENT'
                                                   and coalesce(orig.type::text,'') in ('ORDER_CHARGE','BUFFET_CHARGE','CORRECTION')))
                                         then e.amount else 0 end),0)
                  from ledger.ledger_entries e
                  left join ledger.ledger_transactions t on t.id = e.transaction_id
                  left join ledger.ledger_transactions orig on orig.id = t.reverses_transaction_id
                 where e.tenant_id = ? and e.employee_id = ?
                   and e.account in ('EMPLOYEE_RECEIVABLE','COMPANY_SUBSIDY_EXPENSE')
                """, (rs, n) -> new Totals(Money.of(rs.getBigDecimal(2), Money.EGP), Money.of(rs.getBigDecimal(3), Money.EGP),
                        Money.of(rs.getBigDecimal(1), Money.EGP), Money.of(rs.getBigDecimal(4), Money.EGP)),
                tenantId, employeeId).stream().findFirst()
                .orElse(new Totals(Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP)));
        AllowancePolicy policy = policyFor(tenantId, employeeId);
        RemainingAllowance remaining = AllowanceCalculator.remaining(policy, entries, at);
        // What the one number is made of: food orders, buffet reservations, and the members' shares of group orders.
        record Split(Money orders, Money buffet, Money group, Money ordersTotal, Money ordersPaidCash) {}
        Split split = db.query("""
                select
                  coalesce(sum(case when en.transaction_type='ORDER_CHARGE' and exists (select 1 from ordering.orders o where o.id=en.order_id and o.tenant_id=en.tenant_id) then en.amount
                                    -- A cancelled order gives the money back: its reversal belongs to the orders bucket too,
                                    -- or the person keeps reading a debt for an order they cancelled.
                                    when en.transaction_type='CANCELLATION_ADJUSTMENT'
                                         and exists (select 1 from ordering.orders oo where oo.id=en.order_id and oo.tenant_id=en.tenant_id)
                                         and exists (select 1 from ledger.ledger_transactions t
                                                       join ledger.ledger_entries orig on orig.transaction_id=t.reverses_transaction_id
                                                      where t.id=en.transaction_id and orig.order_id=en.order_id and orig.transaction_type='ORDER_CHARGE')
                                    then en.amount else 0 end),0),
                  coalesce(sum(case when en.transaction_type='BUFFET_CHARGE'
                                     or (en.transaction_type='ORDER_CHARGE' and exists (select 1 from buffet_reservations r where r.id=en.order_id and r.tenant_id=en.tenant_id))
                                     or (en.transaction_type='CASH_COLLECTION' and exists (select 1 from buffet_reservations r where r.id=en.order_id and r.tenant_id=en.tenant_id))
                                     -- A cancelled reservation gives the money back: its reversal belongs to the buffet
                                     -- bucket too, or the person keeps reading a debt for food they cancelled.
                                     or (en.transaction_type='CANCELLATION_ADJUSTMENT' and exists (
                                           select 1 from ledger.ledger_transactions t
                                             join ledger.ledger_entries o on o.transaction_id=t.reverses_transaction_id
                                            where t.id=en.transaction_id and o.order_id=en.order_id and o.transaction_type in ('BUFFET_CHARGE','CASH_COLLECTION')))
                                   then en.amount else 0 end),0),
                  coalesce(sum(case when en.transaction_type='ORDER_CHARGE' and exists (select 1 from ordering.group_orders g where g.id=en.order_id and g.tenant_id=en.tenant_id) then en.amount
                                    when en.transaction_type='CANCELLATION_ADJUSTMENT'
                                         and exists (select 1 from ordering.group_orders gg where gg.id=en.order_id and gg.tenant_id=en.tenant_id)
                                         and exists (select 1 from ledger.ledger_transactions t
                                                       join ledger.ledger_entries orig on orig.transaction_id=t.reverses_transaction_id
                                                      where t.id=en.transaction_id and orig.order_id=en.order_id and orig.transaction_type='ORDER_CHARGE')
                                    then en.amount else 0 end),0),
                  coalesce((select sum(o.employee_pays) from ordering.orders o where o.tenant_id=? and o.employee_id=?
                              and o.status not in ('CANCELLED','REJECTED','SHARED')),0),
                  coalesce((select sum(o.employee_pays) from ordering.orders o where o.tenant_id=? and o.employee_id=?
                              and o.status not in ('CANCELLED','REJECTED','SHARED') and o.payment_mode='CASH'),0)
                from ledger.ledger_entries en
                where en.tenant_id=? and en.employee_id=? and en.account='EMPLOYEE_RECEIVABLE'
                """,(rs,n)->new Split(Money.of(rs.getBigDecimal(1),Money.EGP),Money.of(rs.getBigDecimal(2),Money.EGP),
                    Money.of(rs.getBigDecimal(3),Money.EGP),Money.of(rs.getBigDecimal(4),Money.EGP),Money.of(rs.getBigDecimal(5),Money.EGP)),
                tenantId, employeeId, tenantId, employeeId, tenantId, employeeId).stream().findFirst()
                .orElse(new Split(Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP), Money.zero(Money.EGP)));
        return new WalletView(w.spending(), w.paid(), w.outstanding(), w.company(),
                policy == null ? null : policy.monthlyAmount(), remaining.monthly(), remaining.daily(),
                split.orders(), split.buffet(), split.group(), split.ordersTotal(), split.ordersPaidCash());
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
