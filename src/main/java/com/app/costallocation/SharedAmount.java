package com.app.costallocation;

import com.app.shared.DomainException;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** An amount to be split plus the rule. {@code manualWeights} is only read when the rule is MANUAL. */
public record SharedAmount(Money amount, AllocationRule rule, Map<UUID, BigDecimal> manualWeights) {
    public SharedAmount {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(rule, "rule");
        if (amount.isNegative()) throw new DomainException("A shared amount cannot be negative; use a negated result for refunds");
        manualWeights = manualWeights == null ? Map.of() : Map.copyOf(manualWeights);
    }

    public static SharedAmount of(Money amount, AllocationRule rule) { return new SharedAmount(amount, rule, null); }
    public static SharedAmount manual(Money amount, Map<UUID, BigDecimal> weights) { return new SharedAmount(amount, AllocationRule.MANUAL, weights); }
    public static SharedAmount none(Currency currency) { return new SharedAmount(Money.zero(currency), AllocationRule.EQUAL, null); }
}
