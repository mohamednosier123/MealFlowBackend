package com.app.pricing;

import com.app.shared.DomainException;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * A configurable company subsidy rule. Policies are data owned by a tenant, never code constants.
 *
 * @param scopeRef       id of the targeted item/category/service/department (null for COMPANY scope)
 * @param value          amount for FIXED_AMOUNT, percent (0-100] for the percentage kinds
 * @param maxPerOrder    upper bound of what this policy may pay per order (null = unbounded)
 * @param serviceType    restricts the policy to one service type (null = any)
 * @param effectiveFrom  inclusive start (null = always)
 * @param effectiveTo    exclusive end (null = open ended)
 * @param days           weekdays on which the policy applies (empty = every day)
 * @param timeFrom       daily window start, inclusive (null = whole day); the window may wrap past midnight
 * @param timeTo         daily window end, exclusive
 * @param minOrderValue  minimum value of the items in the order (null = none)
 * @param blockWhenExceeded if the employee limits cut this policy's subsidy, reject the order instead of reducing it
 */
public record SubsidyPolicy(
        UUID id,
        String name,
        String nameAr,
        PolicyScope scope,
        String scopeRef,
        SubsidyKind kind,
        BigDecimal value,
        Money maxPerOrder,
        ServiceType serviceType,
        Instant effectiveFrom,
        Instant effectiveTo,
        Set<DayOfWeek> days,
        LocalTime timeFrom,
        LocalTime timeTo,
        Money minOrderValue,
        boolean blockWhenExceeded,
        boolean active) {

    public SubsidyPolicy {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(value, "value");
        if (name == null || name.isBlank()) throw new DomainException("Policy name is required");
        if (scope != PolicyScope.COMPANY && (scopeRef == null || scopeRef.isBlank())) {
            throw new DomainException("scopeRef is required for scope " + scope);
        }
        if (value.signum() <= 0) throw new DomainException("Policy value must be positive");
        if (kind != SubsidyKind.FIXED_AMOUNT && value.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new DomainException("A percentage cannot exceed 100");
        }
        if (effectiveFrom != null && effectiveTo != null && !effectiveTo.isAfter(effectiveFrom)) {
            throw new DomainException("effectiveTo must be after effectiveFrom");
        }
        if ((timeFrom == null) != (timeTo == null)) throw new DomainException("timeFrom and timeTo go together");
        days = days == null ? Set.of() : Set.copyOf(days);
    }

    public SubsidyPolicy withActive(boolean newActive) {
        return new SubsidyPolicy(id, name, nameAr, scope, scopeRef, kind, value, maxPerOrder, serviceType, effectiveFrom, effectiveTo,
                days, timeFrom, timeTo, minOrderValue, blockWhenExceeded, newActive);
    }

    public boolean isDeliveryPolicy() { return kind == SubsidyKind.DELIVERY_FEE_PERCENTAGE; }

    /** Time, weekday, activity and minimum-value conditions. */
    public boolean eligible(ZonedDateTime at, Money itemsTotal) {
        if (!active) return false;
        Instant t = at.toInstant();
        if (effectiveFrom != null && t.isBefore(effectiveFrom)) return false;
        if (effectiveTo != null && !t.isBefore(effectiveTo)) return false;
        if (!days.isEmpty() && !days.contains(at.getDayOfWeek())) return false;
        if (timeFrom != null) {
            LocalTime now = at.toLocalTime();
            boolean inside = timeFrom.isBefore(timeTo)
                    ? !now.isBefore(timeFrom) && now.isBefore(timeTo)
                    : !now.isBefore(timeFrom) || now.isBefore(timeTo); // wraps midnight
            if (!inside) return false;
        }
        return minOrderValue == null || itemsTotal.compareTo(minOrderValue) >= 0;
    }

    /** Whether this (non-delivery) policy targets the line. */
    public boolean appliesTo(QuoteLine line, String departmentId) {
        if (serviceType != null && serviceType != line.serviceType()) return false;
        return switch (scope) {
            case ITEM -> Objects.equals(scopeRef, line.itemId());
            case CATEGORY -> Objects.equals(scopeRef, line.categoryId());
            case SERVICE -> Objects.equals(scopeRef, line.serviceId());
            case DEPARTMENT -> Objects.equals(scopeRef, departmentId);
            case COMPANY -> true;
        };
    }
}
