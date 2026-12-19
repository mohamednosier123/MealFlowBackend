package com.app.ordering;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.app.costallocation.domain.AllocationEngine;
import com.app.ordering.domain.GroupCosting;
import com.app.ordering.domain.GroupCosting.CartLine;
import com.app.ordering.domain.GroupCosting.MemberCart;
import com.app.ordering.domain.GroupOrderRules;
import com.app.shared.DomainException;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GroupOrderTests {

    private static final UUID FOUL = UUID.randomUUID(), FALAFEL = UUID.randomUUID(), POTATO = UUID.randomUUID(), CAT = UUID.randomUUID();
    private static final UUID MOHAMED = UUID.randomUUID(), AHMED = UUID.randomUUID(), SARA = UUID.randomUUID();
    private final AllocationEngine engine = new AllocationEngine();

    private static Money egp(String v) { return Money.egp(v); }

    private static CartLine foul(int q) { return new CartLine(FOUL, CAT, "Foul", egp("20"), q); }
    private static CartLine falafel(int q) { return new CartLine(FALAFEL, CAT, "Falafel", egp("15"), q); }
    private static CartLine potato(int q) { return new CartLine(POTATO, CAT, "Potato", egp("25"), q); }

    private GroupCosting.Result cost(String fee, GroupCosting.SubsidyOracle oracle, MemberCart... carts) {
        return GroupCosting.compute(Money.EGP, egp(fee), List.of(carts), oracle, engine::allocate);
    }

    private static final GroupCosting.SubsidyOracle NONE = (cart, items, delivery) -> Money.zero(Money.EGP);

    @Test
    void theMohamedAndAhmedExample() {
        // Mohamed: 1 foul + 2 falafel = 20 + 30 = 50. Ahmed: 1 falafel + 1 potato = 15 + 25 = 40. Delivery 20 shared by two.
        GroupCosting.Result r = cost("20", NONE,
                new MemberCart(MOHAMED, List.of(foul(1), falafel(2))),
                new MemberCart(AHMED, List.of(falafel(1), potato(1))));

        assertEquals(egp("60"), r.shares().get(0).employeePays());   // 50 + 10
        assertEquals(egp("50"), r.shares().get(1).employeePays());   // 40 + 10
        assertEquals(egp("10"), r.shares().get(0).delivery());
        assertEquals(egp("110"), r.employeePays());                  // 90 of food + 20 delivery
        assertEquals(egp("90"), r.itemsTotal());

        // what the vendor prepares: 1 foul, 3 falafel, 1 potato
        assertEquals(3, r.consolidated().size());
        assertEquals(1, r.consolidated().get(0).quantity());
        assertEquals(3, r.consolidated().get(1).quantity());
        assertEquals(egp("45"), r.consolidated().get(1).total());
        assertEquals(1, r.consolidated().get(2).quantity());
    }

    @Test
    void aLateAdditionChangesOnlyThatPersonsShare() {
        GroupCosting.Result before = cost("20", NONE,
                new MemberCart(MOHAMED, List.of(foul(1), falafel(2))), new MemberCart(AHMED, List.of(falafel(1), potato(1))));
        GroupCosting.Result after = cost("20", NONE,
                new MemberCart(MOHAMED, List.of(foul(1), falafel(2))), new MemberCart(AHMED, List.of(falafel(1), potato(2))));
        assertEquals(before.shares().get(0).employeePays(), after.shares().get(0).employeePays());
        assertEquals(egp("75"), after.shares().get(1).employeePays());   // 15 + 50 + 10
    }

    @Test
    void deliveryIsSplitOnlyAmongPeopleWhoOrdered() {
        GroupCosting.Result r = cost("30", NONE,
                new MemberCart(MOHAMED, List.of(foul(1))), new MemberCart(SARA, List.of()), new MemberCart(AHMED, List.of(potato(1))));
        assertEquals(2, r.shares().size());
        assertEquals(egp("15"), r.shares().get(0).delivery());
        assertEquals(egp("15"), r.shares().get(1).delivery());
    }

    @Test
    void anUnevenDeliveryFeeStillReconcilesToTheCent() {
        GroupCosting.Result r = cost("10", NONE,
                new MemberCart(MOHAMED, List.of(foul(1))), new MemberCart(AHMED, List.of(foul(1))), new MemberCart(SARA, List.of(foul(1))));
        assertEquals(egp("70"), r.employeePays());                    // 3 x 20 + 10
        assertEquals(egp("3.34"), r.shares().get(0).delivery());
        assertEquals(egp("3.33"), r.shares().get(1).delivery());
    }

    @Test
    void eachPersonGetsTheirOwnSubsidyAndEverythingStillAddsUp() {
        GroupCosting.SubsidyOracle twentyPercentOfItems = (cart, items, delivery) -> items.times(new BigDecimal("0.20"));
        GroupCosting.Result r = cost("20", twentyPercentOfItems,
                new MemberCart(MOHAMED, List.of(foul(1), falafel(2))), new MemberCart(AHMED, List.of(falafel(1), potato(1))));
        assertEquals(egp("10"), r.shares().get(0).companySubsidy());  // 20% of 50
        assertEquals(egp("8"), r.shares().get(1).companySubsidy());   // 20% of 40
        assertEquals(egp("50"), r.shares().get(0).employeePays());    // 50 + 10 - 10
        assertEquals(egp("42"), r.shares().get(1).employeePays());    // 40 + 10 - 8
        assertEquals(egp("18"), r.companySubsidy());
        assertEquals(r.itemsTotal().plus(egp("20")), r.employeePays().plus(r.companySubsidy()));
    }

    @Test
    void nobodyOrderedYetMeansNothingToCharge() {
        GroupCosting.Result r = cost("20", NONE, new MemberCart(MOHAMED, List.of()));
        assertNull(r.allocation());
        assertTrue(r.shares().isEmpty());
        assertEquals(egp("0"), r.employeePays());
    }

    @Test
    void randomSharedOrdersAlwaysReconcile() {
        Random random = new Random(5);
        GroupCosting.SubsidyOracle oracle = (cart, items, delivery) -> items.plus(delivery).times(new BigDecimal("0.15"));
        for (int run = 0; run < 2_000; run++) {
            int people = 1 + random.nextInt(8);
            List<MemberCart> carts = new ArrayList<>();
            for (int i = 0; i < people; i++) {
                List<CartLine> lines = new ArrayList<>();
                if (random.nextInt(5) > 0) lines.add(new CartLine(FOUL, CAT, "Foul", Money.of(BigDecimal.valueOf(1 + random.nextInt(9_000), 2), Money.EGP), 1 + random.nextInt(4)));
                if (random.nextBoolean()) lines.add(new CartLine(POTATO, CAT, "Potato", Money.of(BigDecimal.valueOf(1 + random.nextInt(9_000), 2), Money.EGP), 1 + random.nextInt(3)));
                carts.add(new MemberCart(UUID.randomUUID(), lines));
            }
            Money fee = Money.of(BigDecimal.valueOf(random.nextInt(8_000), 2), Money.EGP);
            GroupCosting.Result r = GroupCosting.compute(Money.EGP, fee, carts, oracle, engine::allocate);
            if (r.allocation() == null) continue;
            assertEquals(r.itemsTotal().plus(fee), r.employeePays().plus(r.companySubsidy()));
            Money consolidatedTotal = Money.zero(Money.EGP);
            for (var line : r.consolidated()) consolidatedTotal = consolidatedTotal.plus(line.total());
            assertEquals(r.itemsTotal(), consolidatedTotal);
            for (var share : r.shares()) assertTrue(!share.employeePays().isNegative());
        }
    }

    // ---- who may change what, until when ----

    @Test
    void itemsCanBeAddedUntilTheKitchenHasFinishedAndReducedOnlyBeforeAcceptance() {
        Map<UUID, Integer> had = Map.of(FOUL, 1);
        Map<UUID, Integer> more = Map.of(FOUL, 1, POTATO, 2);
        Map<UUID, Integer> less = Map.of();

        for (GroupOrderStatus s : new GroupOrderStatus[] {GroupOrderStatus.OPEN, GroupOrderStatus.SUBMITTED, GroupOrderStatus.ACCEPTED, GroupOrderStatus.PREPARING}) {
            GroupOrderRules.checkEdit(s, had, more);                                    // adding is fine
        }
        GroupOrderRules.checkEdit(GroupOrderStatus.OPEN, had, less);                    // reducing before confirmation
        GroupOrderRules.checkEdit(GroupOrderStatus.SUBMITTED, had, less);               // and before the vendor accepts
        assertThrows(DomainException.class, () -> GroupOrderRules.checkEdit(GroupOrderStatus.ACCEPTED, had, less));
        assertThrows(DomainException.class, () -> GroupOrderRules.checkEdit(GroupOrderStatus.PREPARING, had, less));
        assertThrows(DomainException.class, () -> GroupOrderRules.checkEdit(GroupOrderStatus.READY, had, more));
        assertThrows(DomainException.class, () -> GroupOrderRules.checkEdit(GroupOrderStatus.DELIVERED, had, more));
        assertThrows(DomainException.class, () -> GroupOrderRules.checkEdit(GroupOrderStatus.CANCELLED, had, more));
        GroupOrderRules.checkEdit(GroupOrderStatus.READY, had, had);                    // no change is always fine
    }

    @Test
    void theVendorMovesAConfirmedOrderThroughTheSameStatesAsAnIndividualOrder() {
        GroupOrderStatus s = GroupOrderStatus.SUBMITTED;
        s = GroupOrderRules.staffTransition(s, OrderAction.ACCEPT);
        s = GroupOrderRules.staffTransition(s, OrderAction.PREPARE);
        s = GroupOrderRules.staffTransition(s, OrderAction.MARK_READY);
        s = GroupOrderRules.staffTransition(s, OrderAction.DELIVER);
        assertEquals(GroupOrderStatus.DELIVERED, s);
        assertThrows(DomainException.class, () -> GroupOrderRules.staffTransition(GroupOrderStatus.OPEN, OrderAction.ACCEPT));
        assertThrows(DomainException.class, () -> GroupOrderRules.staffTransition(GroupOrderStatus.SUBMITTED, OrderAction.PREPARE));
        assertTrue(GroupOrderRules.releasesMoney(GroupOrderRules.staffTransition(GroupOrderStatus.SUBMITTED, OrderAction.REJECT)));
    }

    @Test
    void confirmingAndCancellingRules() {
        assertTrue(GroupOrderRules.canConfirm(GroupOrderStatus.OPEN));
        assertTrue(!GroupOrderRules.canConfirm(GroupOrderStatus.SUBMITTED));
        assertTrue(GroupOrderRules.canOrganizerCancel(GroupOrderStatus.SUBMITTED));
        assertTrue(!GroupOrderRules.canOrganizerCancel(GroupOrderStatus.ACCEPTED));
        assertTrue(GroupOrderRules.canJoin(GroupOrderStatus.PREPARING));
        assertTrue(!GroupOrderRules.canJoin(GroupOrderStatus.READY));
    }
}
