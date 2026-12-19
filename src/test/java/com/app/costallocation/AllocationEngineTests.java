package com.app.costallocation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.app.costallocation.domain.AllocationEngine;
import com.app.shared.DomainException;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AllocationEngineTests {

    private final AllocationEngine engine = new AllocationEngine();

    private static Money egp(String v) { return Money.egp(v); }

    private static Participant p(UUID id, String items, int qty) { return new Participant(id, egp(items), qty); }

    private static List<Money> pays(AllocationResult r) { return r.lines().stream().map(ParticipantAllocation::employeePays).toList(); }

    @Test
    void breakfastExampleFromTheBusinessRequirements() {
        UUID[] ids = {UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()};
        String[] items = {"80", "90", "100", "110", "120"};
        List<Participant> ps = new ArrayList<>();
        for (int i = 0; i < 5; i++) ps.add(p(ids[i], items[i], 1));

        AllocationResult r = engine.allocate(new AllocationRequest(Money.EGP, ps, null,
                SharedAmount.of(egp("50"), AllocationRule.EQUAL), null,
                SharedAmount.of(egp("100"), AllocationRule.PROPORTIONAL_TO_VALUE)));

        assertEquals(List.of(egp("74"), egp("82"), egp("90"), egp("98"), egp("106")), pays(r));
        assertEquals(egp("550"), r.orderTotal());
        assertEquals(egp("450"), r.employeeContributions());
        assertEquals(egp("100"), r.companyContribution());
    }

    @Test
    void deliveryFeeThatDoesNotDivideEvenlyStillReconciles() {
        List<Participant> ps = List.of(p(UUID.randomUUID(), "10", 1), p(UUID.randomUUID(), "10", 1), p(UUID.randomUUID(), "10", 1));
        AllocationResult r = engine.allocate(new AllocationRequest(Money.EGP, ps, null,
                SharedAmount.of(egp("10"), AllocationRule.EQUAL), null, null));

        assertEquals(List.of(egp("3.34"), egp("3.33"), egp("3.33")), r.lines().stream().map(ParticipantAllocation::delivery).toList());
        assertEquals(egp("40.00"), r.orderTotal());
        assertEquals(egp("40.00"), r.employeeContributions());
    }

    @Test
    void deliveryByQuantity() {
        List<Participant> ps = List.of(p(UUID.randomUUID(), "10", 1), p(UUID.randomUUID(), "20", 2), p(UUID.randomUUID(), "30", 3));
        AllocationResult r = engine.allocate(new AllocationRequest(Money.EGP, ps, null,
                SharedAmount.of(egp("30"), AllocationRule.BY_QUANTITY), null, null));
        assertEquals(List.of(egp("5"), egp("10"), egp("15")), r.lines().stream().map(ParticipantAllocation::delivery).toList());
    }

    @Test
    void manualDistribution() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        AllocationResult r = engine.allocate(new AllocationRequest(Money.EGP, List.of(p(a, "50", 1), p(b, "50", 1)), null,
                SharedAmount.manual(egp("40"), Map.of(a, new BigDecimal("3"), b, new BigDecimal("1"))), null, null));
        assertEquals(egp("30"), r.lines().get(0).delivery());
        assertEquals(egp("10"), r.lines().get(1).delivery());
    }

    @Test
    void manualDistributionNeedsAWeightForEveryone() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertThrows(DomainException.class, () -> engine.allocate(new AllocationRequest(Money.EGP,
                List.of(p(a, "50", 1), p(b, "50", 1)), null,
                SharedAmount.manual(egp("40"), Map.of(a, BigDecimal.ONE)), null, null)));
    }

    @Test
    void discountCannotExceedWhatAParticipantOrdered() {
        UUID small = UUID.randomUUID(), big = UUID.randomUUID();
        AllocationResult r = engine.allocate(new AllocationRequest(Money.EGP, List.of(p(small, "10", 1), p(big, "100", 1)),
                SharedAmount.of(egp("60"), AllocationRule.EQUAL), null, null, null));
        assertEquals(egp("10"), r.lines().get(0).discount()); // capped at what they ordered
        assertEquals(egp("50"), r.lines().get(1).discount()); // the excess moved to the other participant
        assertEquals(egp("50"), r.orderTotal());
    }

    @Test
    void subsidyCannotExceedWhatAParticipantOwes() {
        UUID small = UUID.randomUUID(), big = UUID.randomUUID();
        AllocationResult r = engine.allocate(new AllocationRequest(Money.EGP, List.of(p(small, "10", 1), p(big, "100", 1)),
                null, null, null, SharedAmount.of(egp("90"), AllocationRule.EQUAL)));
        assertEquals(egp("10"), r.lines().get(0).companySubsidy());
        assertEquals(egp("80"), r.lines().get(1).companySubsidy());
        assertEquals(egp("0"), r.lines().get(0).employeePays());
        assertEquals(egp("20"), r.lines().get(1).employeePays());
    }

    @Test
    void subsidyLargerThanTheWholeOrderIsRejected() {
        assertThrows(DomainException.class, () -> engine.allocate(new AllocationRequest(Money.EGP,
                List.of(p(UUID.randomUUID(), "10", 1)), null, null, null, SharedAmount.of(egp("11"), AllocationRule.EQUAL))));
    }

    @Test
    void otherFeesAreSharedAndIncluded() {
        List<Participant> ps = List.of(p(UUID.randomUUID(), "50", 1), p(UUID.randomUUID(), "50", 1));
        AllocationResult r = engine.allocate(new AllocationRequest(Money.EGP, ps, null, null,
                List.of(SharedAmount.of(egp("9"), AllocationRule.EQUAL)), null));
        assertEquals(egp("109"), r.orderTotal());
        assertEquals(List.of(egp("54.50"), egp("54.50")), pays(r));
    }

    @Test
    void cancellationIsTheExactNegationOfTheOriginal() {
        List<Participant> ps = List.of(p(UUID.randomUUID(), "33.33", 1), p(UUID.randomUUID(), "66.67", 2));
        AllocationResult r = engine.allocate(new AllocationRequest(Money.EGP, ps, null,
                SharedAmount.of(egp("7"), AllocationRule.EQUAL), null, SharedAmount.of(egp("10"), AllocationRule.PROPORTIONAL_TO_VALUE)));
        AllocationResult back = r.negated();
        assertEquals(r.orderTotal().negate(), back.orderTotal());
        assertEquals(r.employeeContributions().negate(), back.employeeContributions());
        for (int i = 0; i < r.lines().size(); i++) {
            assertEquals(r.lines().get(i).employeePays().negate(), back.lines().get(i).employeePays());
        }
    }

    @Test
    void sameRequestAlwaysGivesTheSameResult() {
        List<Participant> ps = List.of(p(UUID.randomUUID(), "12.34", 1), p(UUID.randomUUID(), "56.78", 2), p(UUID.randomUUID(), "9.99", 1));
        AllocationRequest req = new AllocationRequest(Money.EGP, ps, SharedAmount.of(egp("5"), AllocationRule.PROPORTIONAL_TO_VALUE),
                SharedAmount.of(egp("33.33"), AllocationRule.BY_QUANTITY), null, SharedAmount.of(egp("17.17"), AllocationRule.EQUAL));
        assertEquals(engine.allocate(req), engine.allocate(req));
    }

    @Test
    void randomOrdersAlwaysReconcileExactly() {
        Random random = new Random(7);
        for (int run = 0; run < 3_000; run++) {
            int n = 1 + random.nextInt(10);
            List<Participant> ps = new ArrayList<>();
            Money itemsSum = Money.zero(Money.EGP);
            for (int i = 0; i < n; i++) {
                Money items = Money.of(BigDecimal.valueOf(random.nextInt(50_000), 2), Money.EGP);
                itemsSum = itemsSum.plus(items);
                ps.add(new Participant(UUID.randomUUID(), items, 1 + random.nextInt(4)));
            }
            Money discount = itemsSum.times(new BigDecimal("0.10"));
            Money delivery = Money.of(BigDecimal.valueOf(random.nextInt(8_000), 2), Money.EGP);
            Money fee = Money.of(BigDecimal.valueOf(random.nextInt(2_000), 2), Money.EGP);
            Money subsidy = itemsSum.minus(discount).plus(delivery).plus(fee).times(new BigDecimal("0.25"));
            AllocationRule[] rules = AllocationRule.values();
            AllocationRule[] safe = {rules[0], rules[1], rules[2]};
            AllocationRequest req = new AllocationRequest(Money.EGP, ps,
                    SharedAmount.of(discount, safe[random.nextInt(3)]), SharedAmount.of(delivery, safe[random.nextInt(3)]),
                    List.of(SharedAmount.of(fee, safe[random.nextInt(3)])), SharedAmount.of(subsidy, safe[random.nextInt(3)]));

            AllocationResult r = engine.allocate(req);

            assertEquals(r.orderTotal(), r.employeeContributions().plus(r.companyContribution()));
            assertEquals(subsidy, r.companyContribution());
            for (ParticipantAllocation l : r.lines()) {
                assertTrue(!l.employeePays().isNegative(), "payment must not be negative");
                assertTrue(!l.discount().isNegative() && l.discount().compareTo(l.itemsTotal()) <= 0, "discount within items");
            }
        }
    }
}
