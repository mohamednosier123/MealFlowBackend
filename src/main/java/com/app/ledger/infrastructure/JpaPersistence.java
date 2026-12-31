package com.app.ledger.infrastructure;

import com.app.ledger.AllowancePolicy;
import com.app.ledger.LedgerAccount;
import com.app.ledger.TransactionType;
import com.app.ledger.domain.AllowanceRepository;
import com.app.ledger.domain.LedgerEntry;
import com.app.ledger.domain.LedgerRepository;
import com.app.ledger.domain.LedgerTransaction;
import com.app.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Entity
@Immutable
@Table(schema = "ledger", name = "ledger_transactions")
class TransactionEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Enumerated(EnumType.STRING) @Column(nullable = false) TransactionType type;
    @Column(name = "idempotency_key", nullable = false) String idempotencyKey;
    @Column(name = "order_id") UUID orderId;
    @Column(name = "actor_id") UUID actorId;
    @Column(name = "reverses_transaction_id") UUID reversesTransactionId;
    @Column(name = "created_at", nullable = false) Instant createdAt;

    protected TransactionEntity() {}

    static TransactionEntity from(LedgerTransaction t) {
        TransactionEntity e = new TransactionEntity();
        e.id = t.id(); e.tenantId = t.tenantId(); e.type = t.type(); e.idempotencyKey = t.idempotencyKey();
        e.orderId = t.orderId(); e.actorId = t.actorId(); e.reversesTransactionId = t.reversesTransactionId(); e.createdAt = t.createdAt();
        return e;
    }
}

@Entity
@Immutable
@Table(schema = "ledger", name = "ledger_entries")
class EntryEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "transaction_id", nullable = false) UUID transactionId;
    @Enumerated(EnumType.STRING) @Column(name = "transaction_type", nullable = false) TransactionType transactionType;
    @Enumerated(EnumType.STRING) @Column(nullable = false) LedgerAccount account;
    @Column(name = "employee_id") UUID employeeId;
    @Column(name = "order_id") UUID orderId;
    @Column(nullable = false) BigDecimal amount;
    @Column(nullable = false) String currency;
    String memo;
    @Column(name = "created_at", nullable = false) Instant createdAt;

    protected EntryEntity() {}

    static EntryEntity from(LedgerEntry x) {
        EntryEntity e = new EntryEntity();
        e.id = x.id(); e.tenantId = x.tenantId(); e.transactionId = x.transactionId(); e.transactionType = x.transactionType();
        e.account = x.account(); e.employeeId = x.employeeId(); e.orderId = x.orderId(); e.amount = x.amount().amount();
        e.currency = x.amount().currency().getCurrencyCode(); e.memo = x.memo(); e.createdAt = x.createdAt();
        return e;
    }

    LedgerEntry toDomain() {
        return new LedgerEntry(id, tenantId, transactionId, transactionType, account, employeeId, orderId,
                Money.of(amount, Currency.getInstance(currency)), memo, createdAt);
    }
}

@Entity
@Table(schema = "ledger", name = "employee_allowances")
class AllowanceEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "employee_id") UUID employeeId;
    @Column(name = "monthly_amount") BigDecimal monthlyAmount;
    @Column(name = "daily_amount") BigDecimal dailyAmount;
    @Column(name = "per_order_cap") BigDecimal perOrderCap;
    @Column(nullable = false) String currency;

    protected AllowanceEntity() {}

    AllowancePolicy toDomain() {
        Currency c = Currency.getInstance(currency);
        return new AllowancePolicy(employeeId, monthlyAmount == null ? null : Money.of(monthlyAmount, c),
                dailyAmount == null ? null : Money.of(dailyAmount, c), perOrderCap == null ? null : Money.of(perOrderCap, c));
    }

    void apply(AllowancePolicy p) {
        monthlyAmount = p.monthlyAmount() == null ? null : p.monthlyAmount().amount();
        dailyAmount = p.dailyAmount() == null ? null : p.dailyAmount().amount();
        perOrderCap = p.perOrderCap() == null ? null : p.perOrderCap().amount();
        currency = Money.EGP.getCurrencyCode();
    }
}

interface SpringDataTransactionRepository extends JpaRepository<TransactionEntity, UUID> {
    Optional<TransactionEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    Optional<TransactionEntity> findByTenantIdAndIdempotencyKey(UUID tenantId, String key);
    boolean existsByTenantIdAndReversesTransactionId(UUID tenantId, UUID transactionId);
}

interface SpringDataEntryRepository extends JpaRepository<EntryEntity, UUID> {
    List<EntryEntity> findAllByTransactionId(UUID transactionId);
    List<EntryEntity> findAllByTenantIdAndEmployeeIdAndAccountInOrderByCreatedAtAsc(UUID tenantId, UUID employeeId, List<LedgerAccount> accounts);
    List<EntryEntity> findByTenantIdAndEmployeeIdAndAccountInOrderByCreatedAtDesc(UUID tenantId, UUID employeeId,
                                                                                 List<LedgerAccount> accounts,
                                                                                 org.springframework.data.domain.Pageable pageable);
}

interface SpringDataAllowanceRepository extends JpaRepository<AllowanceEntity, UUID> {
    Optional<AllowanceEntity> findByTenantIdAndEmployeeIdIsNull(UUID tenantId);
    Optional<AllowanceEntity> findByTenantIdAndEmployeeId(UUID tenantId, UUID employeeId);
}

@Repository
class JpaLedgerRepository implements LedgerRepository {
    private final SpringDataTransactionRepository transactions;
    private final SpringDataEntryRepository entries;

    JpaLedgerRepository(SpringDataTransactionRepository transactions, SpringDataEntryRepository entries) {
        this.transactions = transactions;
        this.entries = entries;
    }

    @Override
    public LedgerTransaction save(LedgerTransaction t) {
        transactions.saveAndFlush(TransactionEntity.from(t));   // the transaction row first, entries reference it
        entries.saveAll(t.entries().stream().map(EntryEntity::from).toList());
        return t;
    }

    @Override
    public Optional<LedgerTransaction> findByIdempotencyKey(UUID tenantId, String key) {
        return transactions.findByTenantIdAndIdempotencyKey(tenantId, key).map(this::assemble);
    }

    @Override
    public Optional<LedgerTransaction> findById(UUID tenantId, UUID id) {
        return transactions.findByTenantIdAndId(tenantId, id).map(this::assemble);
    }

    @Override
    public boolean isReversed(UUID tenantId, UUID transactionId) {
        return transactions.existsByTenantIdAndReversesTransactionId(tenantId, transactionId);
    }

    @Override
    public List<LedgerEntry> findEmployeeEntries(UUID tenantId, UUID employeeId) {
        return entries.findAllByTenantIdAndEmployeeIdAndAccountInOrderByCreatedAtAsc(
                tenantId, employeeId, List.of(LedgerAccount.EMPLOYEE_RECEIVABLE, LedgerAccount.COMPANY_SUBSIDY_EXPENSE))
                .stream().map(EntryEntity::toDomain).toList();
    }

    @Override
    public List<LedgerEntry> findEmployeeHistory(UUID tenantId, UUID employeeId, int page, int size) {
        // What the employee owes and what their allowance paid for: a wallet whose allowance went down has to say
        // where it went, or the drop is unexplained money.
        return entries.findByTenantIdAndEmployeeIdAndAccountInOrderByCreatedAtDesc(
                tenantId, employeeId, List.of(LedgerAccount.EMPLOYEE_RECEIVABLE, LedgerAccount.COMPANY_SUBSIDY_EXPENSE),
                PageRequest.of(page, size))
                .stream().map(EntryEntity::toDomain).toList();
    }

    private LedgerTransaction assemble(TransactionEntity t) {
        List<LedgerEntry> lines = entries.findAllByTransactionId(t.id).stream().map(EntryEntity::toDomain).toList();
        return new LedgerTransaction(t.id, t.tenantId, t.type, t.idempotencyKey, t.orderId, t.actorId, t.reversesTransactionId, t.createdAt, lines);
    }
}

@Repository
class JpaAllowanceRepository implements AllowanceRepository {
    private final SpringDataAllowanceRepository jpa;

    JpaAllowanceRepository(SpringDataAllowanceRepository jpa) { this.jpa = jpa; }

    @Override
    public Optional<AllowancePolicy> findCompanyDefault(UUID tenantId) {
        return jpa.findByTenantIdAndEmployeeIdIsNull(tenantId).map(AllowanceEntity::toDomain);
    }

    @Override
    public Optional<AllowancePolicy> findForEmployee(UUID tenantId, UUID employeeId) {
        return jpa.findByTenantIdAndEmployeeId(tenantId, employeeId).map(AllowanceEntity::toDomain);
    }

    @Override
    public AllowancePolicy save(UUID tenantId, AllowancePolicy policy) {
        AllowanceEntity e = (policy.employeeId() == null
                ? jpa.findByTenantIdAndEmployeeIdIsNull(tenantId)
                : jpa.findByTenantIdAndEmployeeId(tenantId, policy.employeeId())).orElseGet(() -> {
            AllowanceEntity n = new AllowanceEntity();
            n.id = UUID.randomUUID();
            n.tenantId = tenantId;
            n.employeeId = policy.employeeId();
            return n;
        });
        e.apply(policy);
        return jpa.save(e).toDomain();
    }
}
