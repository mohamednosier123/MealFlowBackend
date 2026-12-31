package com.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.app.costallocation.AllocationRequest;
import com.app.costallocation.AllocationResult;
import com.app.costallocation.AllocationRule;
import com.app.costallocation.Participant;
import com.app.costallocation.SharedAmount;
import com.app.costallocation.domain.AllocationEngine;
import com.app.pricing.PolicyScope;
import com.app.pricing.Quote;
import com.app.pricing.QuoteLine;
import com.app.pricing.QuoteRequest;
import com.app.pricing.ServiceType;
import com.app.pricing.SubsidyKind;
import com.app.pricing.SubsidyPolicy;
import com.app.pricing.domain.SubsidyEngine;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * How the ordering module will combine the engines for a group order: split the delivery fee first, quote each
 * employee on their own lines and delivery share, then let the allocation engine reconcile the whole order with the
 * individual subsidies as manual weights.
 */
class GroupPricingCompositionTests {

    @Test
    void groupBreakfastWithPerEmployeeSubsidyReconcilesExactly() {
        String[] items = {"80", "90", "100", "110", "120"};
        UUID[] ids = new UUID[5];
        List<Participant> participants = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids[i] = UUID.randomUUID();
            participants.add(new Participant(ids[i], Money.egp(items[i]), 1));
        }
        Money deliveryFee = Money.egp("50");
        List<Money> deliveryShares = deliveryFee.allocateEvenly(5);

        SubsidyPolicy twentyPercent = new SubsidyPolicy(UUID.randomUUID(), "Breakfast 20%", null, PolicyScope.COMPANY, null,
                SubsidyKind.PERCENTAGE, new BigDecimal("20"), null, null, null, null, Set.of(), null, null, null, false, true);
        ZonedDateTime at = ZonedDateTime.of(2026, 11, 18, 9, 0, 0, 0, ZoneId.of("Africa/Cairo"));

        SubsidyEngine pricing = new SubsidyEngine();
        Map<UUID, BigDecimal> subsidyWeights = new HashMap<>();
        Money companyTotal = Money.zero(Money.EGP);
        for (int i = 0; i < 5; i++) {
            Quote q = pricing.quote(new QuoteRequest(Money.EGP, "dept", at,
                    List.of(new QuoteLine("l" + i, ServiceType.EXTERNAL_ORDER, "item" + i, "breakfast", "svc", Money.egp(items[i]))),
                    deliveryShares.get(i), null), List.of(twentyPercent));
            subsidyWeights.put(ids[i], q.totalSubsidy().amount());
            companyTotal = companyTotal.plus(q.totalSubsidy());
        }

        AllocationResult result = new AllocationEngine().allocate(new AllocationRequest(Money.EGP, participants, null,
                SharedAmount.of(deliveryFee, AllocationRule.EQUAL), null, SharedAmount.manual(companyTotal, subsidyWeights)));

        assertEquals(Money.egp("100"), result.companyContribution());
        assertEquals(Money.egp("450"), result.employeeContributions());
        assertEquals(Money.egp("550"), result.orderTotal());
        assertEquals(List.of(Money.egp("74"), Money.egp("82"), Money.egp("90"), Money.egp("98"), Money.egp("106")),
                result.lines().stream().map(l -> l.employeePays()).toList());
    }
}
