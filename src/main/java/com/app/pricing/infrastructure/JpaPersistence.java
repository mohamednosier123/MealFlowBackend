package com.app.pricing.infrastructure;

import com.app.pricing.PolicyScope;
import com.app.pricing.ServiceType;
import com.app.pricing.SubsidyKind;
import com.app.pricing.SubsidyPolicy;
import com.app.pricing.domain.SubsidyPolicyRepository;
import com.app.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.Currency;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "pricing", name = "subsidy_policies")
class SubsidyPolicyEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(nullable = false) String name;
    @Column(name = "name_ar") String nameAr;
    @Enumerated(EnumType.STRING) @Column(nullable = false) PolicyScope scope;
    @Column(name = "scope_ref") String scopeRef;
    @Enumerated(EnumType.STRING) @Column(nullable = false) SubsidyKind kind;
    @Column(name = "policy_value", nullable = false) BigDecimal value;
    @Column(nullable = false) String currency;
    @Column(name = "max_per_order") BigDecimal maxPerOrder;
    @Enumerated(EnumType.STRING) @Column(name = "service_type") ServiceType serviceType;
    @Column(name = "effective_from") Instant effectiveFrom;
    @Column(name = "effective_to") Instant effectiveTo;
    @Column(nullable = false) String days;
    @Column(name = "time_from") LocalTime timeFrom;
    @Column(name = "time_to") LocalTime timeTo;
    @Column(name = "min_order_value") BigDecimal minOrderValue;
    @Column(name = "block_when_exceeded", nullable = false) boolean blockWhenExceeded;
    @Column(nullable = false) boolean active;

    protected SubsidyPolicyEntity() {}

    static SubsidyPolicyEntity from(UUID tenantId, SubsidyPolicy p) {
        SubsidyPolicyEntity e = new SubsidyPolicyEntity();
        e.id = p.id();
        e.tenantId = tenantId;
        e.name = p.name();
        e.nameAr = p.nameAr();
        e.scope = p.scope();
        e.scopeRef = p.scopeRef();
        e.kind = p.kind();
        e.value = p.value();
        e.currency = Money.EGP.getCurrencyCode();
        e.maxPerOrder = p.maxPerOrder() == null ? null : p.maxPerOrder().amount();
        e.serviceType = p.serviceType();
        e.effectiveFrom = p.effectiveFrom();
        e.effectiveTo = p.effectiveTo();
        e.days = p.days().stream().map(Enum::name).sorted().collect(Collectors.joining(","));
        e.timeFrom = p.timeFrom();
        e.timeTo = p.timeTo();
        e.minOrderValue = p.minOrderValue() == null ? null : p.minOrderValue().amount();
        e.blockWhenExceeded = p.blockWhenExceeded();
        e.active = p.active();
        return e;
    }

    SubsidyPolicy toDomain() {
        Currency c = Currency.getInstance(currency);
        Set<DayOfWeek> daySet = days.isBlank()
                ? Set.of()
                : Arrays.stream(days.split(",")).map(DayOfWeek::valueOf).collect(Collectors.toCollection(() -> EnumSet.noneOf(DayOfWeek.class)));
        return new SubsidyPolicy(id, name, nameAr, scope, scopeRef, kind, value,
                maxPerOrder == null ? null : Money.of(maxPerOrder, c), serviceType, effectiveFrom, effectiveTo,
                daySet, timeFrom, timeTo, minOrderValue == null ? null : Money.of(minOrderValue, c), blockWhenExceeded, active);
    }
}

interface SpringDataSubsidyPolicyRepository extends JpaRepository<SubsidyPolicyEntity, UUID> {
    List<SubsidyPolicyEntity> findAllByTenantId(UUID tenantId);
    Optional<SubsidyPolicyEntity> findByTenantIdAndId(UUID tenantId, UUID id);
}

@Repository
class JpaSubsidyPolicyRepository implements SubsidyPolicyRepository {
    private final SpringDataSubsidyPolicyRepository jpa;

    JpaSubsidyPolicyRepository(SpringDataSubsidyPolicyRepository jpa) { this.jpa = jpa; }

    @Override
    public SubsidyPolicy save(UUID tenantId, SubsidyPolicy policy) {
        // A policy id that already exists under another tenant must never be overwritten.
        jpa.findById(policy.id()).ifPresent(existing -> {
            if (!existing.tenantId.equals(tenantId)) throw new IllegalStateException("Policy id belongs to another tenant");
        });
        return jpa.save(SubsidyPolicyEntity.from(tenantId, policy)).toDomain();
    }

    @Override
    public Optional<SubsidyPolicy> findById(UUID tenantId, UUID id) {
        return jpa.findByTenantIdAndId(tenantId, id).map(SubsidyPolicyEntity::toDomain);
    }

    @Override
    public List<SubsidyPolicy> findAll(UUID tenantId) {
        return jpa.findAllByTenantId(tenantId).stream().map(SubsidyPolicyEntity::toDomain).toList();
    }
}
