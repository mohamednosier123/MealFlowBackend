package com.app.ordering.domain;

import com.app.costallocation.AllocationRequest;
import com.app.costallocation.AllocationResult;
import com.app.costallocation.AllocationRule;
import com.app.costallocation.Participant;
import com.app.costallocation.ParticipantAllocation;
import com.app.costallocation.SharedAmount;
import com.app.ordering.OrderLineView;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Who pays what in a shared order. Delivery is split equally among the people who actually ordered something (a person
 * with no items pays nothing); each person's company subsidy comes from the pricing rules for their own items and share
 * of delivery; the cost allocation engine then reconciles the whole order to the cent.
 */
public final class GroupCosting {

    public record CartLine(UUID itemId, UUID categoryId, String name, Money unitPrice, int quantity, String optionIds, String options) {
        public CartLine(UUID itemId, UUID categoryId, String name, Money unitPrice, int quantity) { this(itemId, categoryId, name, unitPrice, quantity, "", null); }

        public Money total() { return unitPrice.times(BigDecimal.valueOf(quantity)); }
    }

    public record MemberCart(UUID employeeId, List<CartLine> lines) {
        public int quantity() { return lines.stream().mapToInt(CartLine::quantity).sum(); }

        public Money itemsTotal(Currency currency) {
            Money total = Money.zero(currency);
            for (CartLine l : lines) total = total.plus(l.total());
            return total;
        }
    }

    /** How much the company contributes for one person's items and delivery share (the pricing module in production). */
    @FunctionalInterface
    public interface SubsidyOracle {
        Money subsidyFor(MemberCart cart, Money itemsTotal, Money deliveryShare);
    }

    /** {@code allocation} is null when nobody has ordered anything yet. */
    public record Result(List<ParticipantAllocation> shares, AllocationResult allocation, List<OrderLineView> consolidated,
                         Money itemsTotal, Money companySubsidy, Money employeePays) {}

    private GroupCosting() {}

    public static Result compute(Currency currency, Money deliveryFee, List<MemberCart> members, SubsidyOracle oracle,
                                 Function<AllocationRequest, AllocationResult> allocator) {
        List<MemberCart> active = members.stream().filter(m -> m.quantity() > 0).toList();
        List<CartLine> allLines = active.stream().flatMap(m -> m.lines().stream()).toList();
        List<OrderLineView> consolidated = consolidate(allLines);
        if (active.isEmpty()) {
            Money zero = Money.zero(currency);
            return new Result(List.of(), null, consolidated, zero, zero, zero);
        }

        List<Money> deliveryShares = deliveryFee.allocateEvenly(active.size());
        List<Participant> participants = new ArrayList<>();
        Map<UUID, BigDecimal> subsidyWeights = new HashMap<>();
        Money totalSubsidy = Money.zero(currency);
        Money itemsTotal = Money.zero(currency);
        for (int i = 0; i < active.size(); i++) {
            MemberCart cart = active.get(i);
            Money items = cart.itemsTotal(currency);
            Money subsidy = oracle.subsidyFor(cart, items, deliveryShares.get(i));
            Money ceiling = items.plus(deliveryShares.get(i));
            subsidy = subsidy.isNegative() ? Money.zero(currency) : subsidy.min(ceiling);
            participants.add(new Participant(cart.employeeId(), items, cart.quantity()));
            subsidyWeights.put(cart.employeeId(), subsidy.amount());
            totalSubsidy = totalSubsidy.plus(subsidy);
            itemsTotal = itemsTotal.plus(items);
        }

        AllocationResult allocation = allocator.apply(new AllocationRequest(currency, participants, null,
                SharedAmount.of(deliveryFee, AllocationRule.EQUAL), null,
                totalSubsidy.isZero() ? null : SharedAmount.manual(totalSubsidy, subsidyWeights)));
        List<ParticipantAllocation> shares = reconcile(allocation, currency);
        return new Result(shares, allocation, consolidated, itemsTotal, allocation.companyContribution(),
                allocation.employeeContributions());
    }

    /**
     * The parts must add up to the whole, to the piaster: the people's shares of the allowance and of their own money
     * are the order's own figures, not something a cent away from them. When rounding leaves a remainder it lands on one
     * person - the largest share, so the adjustment is the smallest it can be - instead of being lost between lines.
     */
    static List<ParticipantAllocation> reconcile(AllocationResult allocation, Currency currency) {
        List<ParticipantAllocation> lines = new ArrayList<>(allocation.lines());
        if (lines.isEmpty()) return lines;
        Money allowanceSum = Money.zero(currency), paysSum = Money.zero(currency);
        for (ParticipantAllocation l : lines) {
            allowanceSum = allowanceSum.plus(l.companySubsidy());
            paysSum = paysSum.plus(l.employeePays());
        }
        Money allowanceGap = allocation.companyContribution().minus(allowanceSum);
        Money paysGap = allocation.employeeContributions().minus(paysSum);
        if (allowanceGap.isZero() && paysGap.isZero()) return lines;
        int biggest = 0;
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).employeePays().amount().compareTo(lines.get(biggest).employeePays().amount()) > 0) biggest = i;
        }
        ParticipantAllocation l = lines.get(biggest);
        lines.set(biggest, new ParticipantAllocation(l.participantId(), l.itemsTotal(), l.discount(), l.delivery(), l.fees(),
                l.subtotal(), l.companySubsidy().plus(allowanceGap), l.employeePays().plus(paysGap)));
        return lines;
    }

    /** What the vendor prepares: the same dish ordered by several people is one line with the summed quantity. */
    public static List<OrderLineView> consolidate(List<CartLine> lines) {
        // the same dish with the same options is one line; different options (or a different price) stay separate
        Map<String, OrderLineView> byItem = new LinkedHashMap<>();
        for (CartLine l : lines) {
            String key = l.itemId() + "|" + (l.optionIds() == null ? "" : l.optionIds()) + "|" + l.name();
            java.util.List<UUID> ids = l.optionIds() == null || l.optionIds().isEmpty() ? java.util.List.of()
                    : java.util.Arrays.stream(l.optionIds().split(",")).map(UUID::fromString).toList();
            byItem.merge(key, new OrderLineView(l.itemId(), l.name(), l.unitPrice(), l.quantity(), l.total(), l.options(), ids),
                    (a, b) -> new OrderLineView(a.itemId(), a.name(), a.unitPrice(), a.quantity() + b.quantity(), a.total().plus(b.total()), a.options(), a.optionIds()));
        }
        return List.copyOf(byItem.values());
    }
}
