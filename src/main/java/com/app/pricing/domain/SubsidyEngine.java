package com.app.pricing.domain;

import com.app.pricing.EmployeeLimits;
import com.app.pricing.LimitExceededException;
import com.app.pricing.LineQuote;
import com.app.pricing.PolicyScope;
import com.app.pricing.Quote;
import com.app.pricing.QuoteLine;
import com.app.pricing.QuoteRequest;
import com.app.pricing.SubsidyKind;
import com.app.pricing.SubsidyPolicy;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Turns a set of tenant policies into the exact subsidy for one employee's order.
 *
 * Resolution: each line is subsidized by exactly one policy, the most specific that matches
 * (ITEM > CATEGORY > SERVICE > DEPARTMENT > COMPANY); ties go to the latest effectiveFrom, then the smallest id,
 * so the result is deterministic. Policies do not stack. Delivery is handled by DELIVERY_FEE_PERCENTAGE policies
 * with the same rule. Finally the employee limits cap the total company contribution.
 */
public final class SubsidyEngine {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private static final Comparator<SubsidyPolicy> PRECEDENCE = Comparator
            .comparingInt((SubsidyPolicy p) -> p.scope().specificity())
            .thenComparing(p -> p.effectiveFrom() == null ? Instant.MIN : p.effectiveFrom())
            .thenComparing(p -> p.id().toString(), Comparator.reverseOrder());

    public Quote quote(QuoteRequest req, Collection<SubsidyPolicy> policies) {
        Currency c = req.currency();
        List<QuoteLine> lines = req.lines();
        int n = lines.size();
        Money itemsTotal = Money.sum(lines.stream().map(QuoteLine::total).toList(), c);
        List<com.app.pricing.SubsidyNote> notes = new ArrayList<>();

        List<SubsidyPolicy> eligible = policies.stream().filter(p -> p.eligible(req.at(), itemsTotal)).toList();

        // 1. an item's own flag comes first; only lines without one look for a policy
        SubsidyPolicy[] chosen = new SubsidyPolicy[n];
        com.app.pricing.ItemSubsidyFlag[] flagged = new com.app.pricing.ItemSubsidyFlag[n];
        for (int i = 0; i < n; i++) {
            QuoteLine line = lines.get(i);
            com.app.pricing.ItemSubsidyFlag flag = line.itemId() == null ? null : req.itemFlags().get(line.itemId());
            if (flag != null) {
                flagged[i] = flag;
                chosen[i] = null;
                continue;
            }
            chosen[i] = eligible.stream()
                    .filter(p -> p.kind() != SubsidyKind.DELIVERY_FEE_PERCENTAGE && p.appliesTo(line, req.departmentId()))
                    .max(PRECEDENCE).orElse(null);
        }

        // 2. subsidy per line, computed per policy group
        Money[] lineSubsidy = new Money[n];
        for (int i = 0; i < n; i++) lineSubsidy[i] = Money.zero(c);
        for (int i = 0; i < n; i++) {
            com.app.pricing.ItemSubsidyFlag flag = flagged[i];
            if (flag == null) continue;
            Money total = lines.get(i).total();
            lineSubsidy[i] = switch (flag.owner()) {
                case COMPANY -> total;
                case EMPLOYEE -> Money.zero(c);
                case PARTIAL -> total.times(flag.percent().divide(HUNDRED));
            };
            notes.add(new com.app.pricing.SubsidyNote(null, "item flag " + flag.owner(), null, "ITEM", "ITEM_FLAG",
                    flag.percent(), lineSubsidy[i]));
        }
        Map<UUID, List<Integer>> groups = new LinkedHashMap<>();
        Map<UUID, SubsidyPolicy> byId = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            if (chosen[i] == null) continue;
            groups.computeIfAbsent(chosen[i].id(), k -> new ArrayList<>()).add(i);
            byId.put(chosen[i].id(), chosen[i]);
        }
        for (Map.Entry<UUID, List<Integer>> g : groups.entrySet()) {
            SubsidyPolicy p = byId.get(g.getKey());
            List<Integer> idx = g.getValue();
            List<Money> totals = idx.stream().map(i -> lines.get(i).total()).toList();
            Money groupTotal = Money.sum(totals, c);
            List<Money> parts;
            if (p.kind() == SubsidyKind.PERCENTAGE) {
                BigDecimal factor = p.value().divide(HUNDRED);
                parts = totals.stream().map(t -> t.times(factor)).toList();
                Money sum = Money.sum(parts, c);
                if (p.maxPerOrder() != null && sum.compareTo(p.maxPerOrder()) > 0) {
                    parts = p.maxPerOrder().allocate(parts.stream().map(Money::amount).toList());
                }
            } else { // FIXED_AMOUNT
                Money amount = Money.of(p.value(), c).min(groupTotal);
                if (p.maxPerOrder() != null) amount = amount.min(p.maxPerOrder());
                parts = groupTotal.isZero()
                        ? totals.stream().map(t -> Money.zero(c)).toList()
                        : amount.allocate(totals.stream().map(Money::amount).toList());
            }
            for (int k = 0; k < idx.size(); k++) lineSubsidy[idx.get(k)] = parts.get(k);
            notes.add(note(p, Money.sum(parts, c)));
        }

        // 3. delivery fee subsidy
        Money deliverySubsidy = Money.zero(c);
        Optional<SubsidyPolicy> deliveryPolicy = eligible.stream()
                .filter(SubsidyPolicy::isDeliveryPolicy)
                .filter(p -> appliesToOrder(p, lines, req.departmentId()))
                .max(PRECEDENCE);
        if (deliveryPolicy.isPresent() && req.deliveryFee().isPositive()) {
            SubsidyPolicy p = deliveryPolicy.get();
            deliverySubsidy = req.deliveryFee().times(p.value().divide(HUNDRED));
            if (p.maxPerOrder() != null) deliverySubsidy = deliverySubsidy.min(p.maxPerOrder());
            notes.add(note(p, deliverySubsidy));
        }

        // 4. employee limits cap the company's total
        List<Money> components = new ArrayList<>(List.of(lineSubsidy));
        components.add(deliverySubsidy);
        Money total = Money.sum(components, c);
        Money allowed = allowedTotal(req.limits());
        if (allowed != null && total.compareTo(allowed) > 0) {
            boolean block = byId.values().stream().anyMatch(SubsidyPolicy::blockWhenExceeded)
                    || (deliveryPolicy.isPresent() && deliveryPolicy.get().blockWhenExceeded());
            if (block) throw new LimitExceededException("subsidy " + total + " exceeds the remaining limit " + allowed);
            components = allowed.allocate(components.stream().map(Money::amount).toList());
            notes.add(new com.app.pricing.SubsidyNote(null, null, null, "COMPANY", "LIMIT_CAP", null, allowed));
            for (int i = 0; i < n; i++) lineSubsidy[i] = components.get(i);
            deliverySubsidy = components.get(n);
            total = allowed;
        }

        List<LineQuote> lineQuotes = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            QuoteLine l = lines.get(i);
            lineQuotes.add(new LineQuote(l.lineId(), l.total(), lineSubsidy[i], l.total().minus(lineSubsidy[i]),
                    chosen[i] == null ? null : chosen[i].id()));
        }
        Money employeePays = itemsTotal.plus(req.deliveryFee()).minus(total);
        return new Quote(lineQuotes, itemsTotal, req.deliveryFee(), deliverySubsidy, total, employeePays, notes);
    }

    private static boolean appliesToOrder(SubsidyPolicy p, List<QuoteLine> lines, String departmentId) {
        if (p.serviceType() != null && lines.stream().noneMatch(l -> l.serviceType() == p.serviceType())) return false;
        return switch (p.scope()) {
            case COMPANY -> true;
            case DEPARTMENT -> p.scopeRef().equals(departmentId);
            case SERVICE -> lines.stream().anyMatch(l -> p.scopeRef().equals(l.serviceId()));
            case ITEM, CATEGORY -> false; // delivery is not tied to a single item or category
        };
    }

    private static Money allowedTotal(EmployeeLimits limits) {
        Money allowed = null;
        for (Money m : new Money[] {limits.perOrderSubsidyCap(), limits.dailySubsidyRemaining(), limits.monthlySubsidyRemaining()}) {
            if (m == null) continue;
            Money nonNegative = m.isNegative() ? Money.zero(m.currency()) : m;
            allowed = allowed == null ? nonNegative : allowed.min(nonNegative);
        }
        return allowed;
    }

    private static com.app.pricing.SubsidyNote note(SubsidyPolicy p, Money amount) {
        return new com.app.pricing.SubsidyNote(p.id(), p.name(), p.nameAr(), p.scope().name(), p.kind().name(), p.value(), amount);
    }
}
