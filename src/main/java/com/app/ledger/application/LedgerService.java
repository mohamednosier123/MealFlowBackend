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

    LedgerService(LedgerRepository ledger, AllowanceRepository allowances) {
        this.ledger = ledger;
        this.allowances = allowances;
    }

    @Override
    public PostedTransaction postOrderCharge(UUID tenantId, UUID orderId, AllocationResult allocation, UUID actorId, String key) {
        return post(tenantId, key, () -> Postings.orderCharge(tenantId, orderId, allocation, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postGroupOrderCharge(UUID tenantId, UUID groupOrderId, UUID organizerId, com.app.shared.Money total,
                                                 java.util.Map<UUID, com.app.shared.Money> cashByMember,
                                                 java.util.Map<UUID, com.app.shared.Money> allowanceByMember, UUID actorId, String key) {
        return post(tenantId, key, () -> com.app.ledger.domain.Postings.groupOrderCharge(tenantId, groupOrderId, organizerId, total,
                cashByMember, allowanceByMember, actorId, key, Instant.now()));
    }

    @Override
    public PostedTransaction postOrganizerReceivable(UUID tenantId, UUID groupOrderId, UUID organizerId,
                                                    java.util.Map<UUID, com.app.shared.Money> allowanceByMember, UUID actorId, String key) {
        return post(tenantId, key, () -> com.app.ledger.domain.Postings.organizerReceivable(tenantId, groupOrderId, organizerId,
                allowanceByMember, actorId, key, Instant.now()));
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
        WalletCalculator.Wallet w = WalletCalculator.compute(entries, Money.EGP);
        AllowancePolicy policy = policyFor(tenantId, employeeId);
        RemainingAllowance remaining = AllowanceCalculator.remaining(policy, entries, at);
        return new WalletView(w.totalSpending(), w.amountPaid(), w.outstanding(), w.companyContributions(),
                policy == null ? null : policy.monthlyAmount(), remaining.monthly(), remaining.daily());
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
