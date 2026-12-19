package com.app.costallocation.domain;

import com.app.costallocation.AllocationMismatchException;
import com.app.costallocation.AllocationRequest;
import com.app.costallocation.AllocationResult;
import com.app.costallocation.Participant;
import com.app.costallocation.ParticipantAllocation;
import com.app.costallocation.SharedAmount;
import com.app.shared.DomainException;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;

/**
 * Splits discounts, delivery fee, other fees and the company subsidy between participants.
 * Every split uses the largest remainder method (Money.allocate), so parts add up to the exact shared amount.
 * Discounts and subsidies are capped per participant (a discount cannot exceed what the person ordered, a subsidy
 * cannot exceed what the person owes); any excess is redistributed to the participants who still have room.
 */
public final class AllocationEngine {

    public AllocationResult allocate(AllocationRequest r) {
        Currency c = r.currency();
        List<Participant> ps = r.participants();
        int n = ps.size();

        List<Money> items = ps.stream().map(Participant::itemsTotal).toList();
        List<Money> discount = allocateCapped(r.discount(), ps, items);
        List<Money> delivery = allocateUncapped(r.deliveryFee(), ps);
        List<Money> fees = zeros(n, c);
        for (SharedAmount fee : r.otherFees()) fees = add(fees, allocateUncapped(fee, ps));

        List<Money> subtotal = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            subtotal.add(items.get(i).minus(discount.get(i)).plus(delivery.get(i)).plus(fees.get(i)));
        }
        List<Money> subsidy = allocateCapped(r.companySubsidy(), ps, subtotal);

        List<ParticipantAllocation> lines = new ArrayList<>(n);
        List<Money> pays = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Money pay = subtotal.get(i).minus(subsidy.get(i));
            pays.add(pay);
            lines.add(new ParticipantAllocation(ps.get(i).id(), items.get(i), discount.get(i), delivery.get(i),
                    fees.get(i), subtotal.get(i), subsidy.get(i), pay));
        }

        Money orderTotal = Money.sum(subtotal, c);
        Money company = Money.sum(subsidy, c);
        Money employees = Money.sum(pays, c);

        Money expectedTotal = Money.sum(items, c).minus(r.discount().amount()).plus(r.deliveryFee().amount());
        for (SharedAmount fee : r.otherFees()) expectedTotal = expectedTotal.plus(fee.amount());
        if (!orderTotal.equals(expectedTotal)) {
            throw new AllocationMismatchException("order total " + orderTotal + " != expected " + expectedTotal);
        }
        if (!employees.plus(company).equals(orderTotal)) {
            throw new AllocationMismatchException("employees " + employees + " + company " + company + " != total " + orderTotal);
        }
        if (!company.equals(r.companySubsidy().amount())) {
            throw new AllocationMismatchException("allocated subsidy " + company + " != requested " + r.companySubsidy().amount());
        }
        return new AllocationResult(r, lines, orderTotal, company, employees);
    }

    // ---- splitting ----

    private List<Money> allocateUncapped(SharedAmount shared, List<Participant> ps) {
        Currency c = shared.amount().currency();
        if (shared.amount().isZero()) return zeros(ps.size(), c);
        return shared.amount().allocate(weights(shared, ps));
    }

    private List<Money> allocateCapped(SharedAmount shared, List<Participant> ps, List<Money> caps) {
        Money amount = shared.amount();
        Currency c = amount.currency();
        int n = ps.size();
        if (amount.isZero()) return zeros(n, c);
        if (amount.compareTo(Money.sum(caps, c)) > 0) {
            throw new DomainException("Amount " + amount + " exceeds what participants can absorb (" + Money.sum(caps, c) + ")");
        }

        List<BigDecimal> base = weights(shared, ps);
        Money[] result = new Money[n];
        boolean[] done = new boolean[n];
        for (int i = 0; i < n; i++) {
            result[i] = Money.zero(c);
            done[i] = caps.get(i).isZero();
        }

        Money remaining = amount;
        while (remaining.isPositive()) {
            List<BigDecimal> w = new ArrayList<>(n);
            boolean anyWeight = false;
            for (int i = 0; i < n; i++) {
                BigDecimal v = done[i] ? BigDecimal.ZERO : base.get(i);
                anyWeight |= v.signum() > 0;
                w.add(v);
            }
            if (!anyWeight) { // chosen rule gives no weight to anyone with room left: fall back to equal among them
                for (int i = 0; i < n; i++) {
                    w.set(i, done[i] ? BigDecimal.ZERO : BigDecimal.ONE);
                    anyWeight |= !done[i];
                }
                if (!anyWeight) throw new DomainException("Amount exceeds what participants can absorb");
            }

            List<Money> parts = remaining.allocate(w);
            boolean capped = false;
            for (int i = 0; i < n; i++) {
                if (!done[i] && result[i].plus(parts.get(i)).compareTo(caps.get(i)) > 0) {
                    result[i] = caps.get(i);
                    done[i] = true;
                    capped = true;
                }
            }
            if (!capped) {
                for (int i = 0; i < n; i++) result[i] = result[i].plus(parts.get(i));
                remaining = Money.zero(c);
            } else {
                remaining = amount.minus(Money.sum(List.of(result), c));
            }
        }
        return List.of(result);
    }

    private List<BigDecimal> weights(SharedAmount shared, List<Participant> ps) {
        List<BigDecimal> w = new ArrayList<>(ps.size());
        for (Participant p : ps) {
            switch (shared.rule()) {
                case EQUAL -> w.add(BigDecimal.ONE);
                case PROPORTIONAL_TO_VALUE -> w.add(p.itemsTotal().amount());
                case BY_QUANTITY -> w.add(BigDecimal.valueOf(p.quantity()));
                case MANUAL -> {
                    BigDecimal v = shared.manualWeights().get(p.id());
                    if (v == null) throw new DomainException("Missing manual weight for participant " + p.id());
                    w.add(v);
                }
            }
        }
        boolean allZero = w.stream().allMatch(v -> v.signum() == 0);
        if (allZero && shared.rule() != com.app.costallocation.AllocationRule.MANUAL) {
            w.replaceAll(v -> BigDecimal.ONE); // nothing to be proportional to: split equally
        }
        return w;
    }

    private static List<Money> zeros(int n, Currency c) {
        List<Money> z = new ArrayList<>(n);
        for (int i = 0; i < n; i++) z.add(Money.zero(c));
        return z;
    }

    private static List<Money> add(List<Money> a, List<Money> b) {
        List<Money> out = new ArrayList<>(a.size());
        for (int i = 0; i < a.size(); i++) out.add(a.get(i).plus(b.get(i)));
        return out;
    }
}
