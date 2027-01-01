package com.app.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.app.pricing.domain.SubsidyEngine;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SubsidyEngineTests {

    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");
    // Wednesday 2026-11-18 09:00 in Cairo
    private static final ZonedDateTime WEDNESDAY_9AM = ZonedDateTime.of(2026, 11, 18, 9, 0, 0, 0, CAIRO);

    private final SubsidyEngine engine = new SubsidyEngine();

    private static Money egp(String v) { return Money.egp(v); }

    private static QuoteLine line(String id, ServiceType type, String item, String category, String service, String total) {
        return new QuoteLine(id, type, item, category, service, egp(total));
    }

    private static QuoteRequest request(ZonedDateTime at, String delivery, EmployeeLimits limits, QuoteLine... lines) {
        return new QuoteRequest(Money.EGP, "dept-1", at, List.of(lines), egp(delivery), limits);
    }

    private static SubsidyPolicy policy(String name, PolicyScope scope, String ref, SubsidyKind kind, String value) {
        return new SubsidyPolicy(UUID.randomUUID(), name, null, scope, ref, kind, new BigDecimal(value), null, null,
                null, null, Set.of(), null, null, null, false, true);
    }

    private static SubsidyPolicy with(SubsidyPolicy p, Money maxPerOrder, ServiceType type, Instant from, Instant to,
                                      Set<DayOfWeek> days, LocalTime tf, LocalTime tt, Money minOrder, boolean block) {
        return new SubsidyPolicy(p.id(), p.name(), p.nameAr(), p.scope(), p.scopeRef(), p.kind(), p.value(), maxPerOrder, type,
                from, to, days, tf, tt, minOrder, block, true);
    }

    @Test
    void percentageSubsidyAppliesToEveryMatchingLine() {
        SubsidyPolicy twenty = policy("Breakfast 20%", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20");
        Quote q = engine.quote(request(WEDNESDAY_9AM, "0", null,
                line("a", ServiceType.EXTERNAL_ORDER, "i1", "c1", "s1", "80"),
                line("b", ServiceType.EXTERNAL_ORDER, "i2", "c1", "s1", "20")), List.of(twenty));
        assertEquals(egp("20"), q.totalSubsidy());
        assertEquals(egp("80"), q.employeePays());
        assertEquals(egp("16"), q.lines().get(0).subsidy());
    }

    @Test
    void mostSpecificPolicyWins() {
        SubsidyPolicy company = policy("Company 20%", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20");
        SubsidyPolicy item = policy("Tea is free", PolicyScope.ITEM, "tea", SubsidyKind.PERCENTAGE, "100");
        Quote q = engine.quote(request(WEDNESDAY_9AM, "0", null,
                line("tea", ServiceType.INTERNAL_FREE, "tea", "drinks", "buffet", "5"),
                line("sandwich", ServiceType.INTERNAL_PAID, "sandwich", "food", "buffet", "50")), List.of(company, item));
        assertEquals(egp("5"), q.lines().get(0).subsidy());   // item policy: 100%
        assertEquals(egp("10"), q.lines().get(1).subsidy());  // company policy: 20%
        assertEquals(item.id(), q.lines().get(0).policyId());
    }

    @Test
    void freeInternalServiceCostsTheEmployeeNothing() {
        SubsidyPolicy free = with(policy("Free buffet", PolicyScope.SERVICE, "buffet", SubsidyKind.PERCENTAGE, "100"),
                null, ServiceType.INTERNAL_FREE, null, null, Set.of(), null, null, null, false);
        Quote q = engine.quote(request(WEDNESDAY_9AM, "0", null, line("tea", ServiceType.INTERNAL_FREE, "tea", "drinks", "buffet", "5")), List.of(free));
        assertEquals(egp("0"), q.employeePays());
    }

    @Test
    void policyForAnotherServiceTypeDoesNotApply() {
        SubsidyPolicy free = with(policy("Free buffet", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "100"),
                null, ServiceType.INTERNAL_FREE, null, null, Set.of(), null, null, null, false);
        Quote q = engine.quote(request(WEDNESDAY_9AM, "0", null, line("x", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "40")), List.of(free));
        assertEquals(egp("0"), q.totalSubsidy());
        assertNull(q.lines().get(0).policyId());
    }

    @Test
    void fixedAmountIsSharedAcrossLinesAndNeverExceedsTheirCost() {
        SubsidyPolicy fixed = policy("Company pays 100", PolicyScope.COMPANY, null, SubsidyKind.FIXED_AMOUNT, "100");
        Quote q = engine.quote(request(WEDNESDAY_9AM, "0", null,
                line("a", ServiceType.EXTERNAL_ORDER, "i1", "c", "s", "150"),
                line("b", ServiceType.EXTERNAL_ORDER, "i2", "c", "s", "50")), List.of(fixed));
        assertEquals(egp("100"), q.totalSubsidy());
        assertEquals(egp("75"), q.lines().get(0).subsidy());
        assertEquals(egp("25"), q.lines().get(1).subsidy());

        Quote small = engine.quote(request(WEDNESDAY_9AM, "0", null, line("a", ServiceType.EXTERNAL_ORDER, "i1", "c", "s", "30")), List.of(fixed));
        assertEquals(egp("30"), small.totalSubsidy());
        assertEquals(egp("0"), small.employeePays());
    }

    @Test
    void maxPerOrderCapsThePolicy() {
        SubsidyPolicy capped = with(policy("50% up to 20", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "50"),
                egp("20"), null, null, null, Set.of(), null, null, null, false);
        Quote q = engine.quote(request(WEDNESDAY_9AM, "0", null, line("a", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "100")), List.of(capped));
        assertEquals(egp("20"), q.totalSubsidy());
        assertEquals(egp("80"), q.employeePays());
    }

    @Test
    void theDeliveryFeeIsNeverSubsidised() {
        SubsidyPolicy delivery = policy("Half the delivery", PolicyScope.COMPANY, null, SubsidyKind.DELIVERY_FEE_PERCENTAGE, "50");
        Quote q = engine.quote(request(WEDNESDAY_9AM, "10", null, line("a", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "80")), List.of(delivery));
        assertEquals(egp("0"), q.deliverySubsidy());
        assertEquals(egp("90"), q.employeePays());
    }

    @Test
    void remainingMonthlyAllowanceCapsTheSubsidy() {
        SubsidyPolicy twenty = policy("20%", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20");
        EmployeeLimits limits = new EmployeeLimits(null, null, egp("12"));
        Quote q = engine.quote(request(WEDNESDAY_9AM, "0", limits,
                line("a", ServiceType.EXTERNAL_ORDER, "i1", "c", "s", "100"),
                line("b", ServiceType.EXTERNAL_ORDER, "i2", "c", "s", "50")), List.of(twenty));
        assertEquals(egp("12"), q.totalSubsidy());
        assertEquals(egp("138"), q.employeePays());
        assertTrue(q.notes().stream().anyMatch(n -> "LIMIT_CAP".equals(n.kind())));
    }

    @Test
    void exhaustedAllowanceMeansNoSubsidyButTheOrderStillWorks() {
        SubsidyPolicy twenty = policy("20%", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20");
        Quote q = engine.quote(request(WEDNESDAY_9AM, "0", new EmployeeLimits(null, egp("0"), null),
                line("a", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "100")), List.of(twenty));
        assertEquals(egp("0"), q.totalSubsidy());
        assertEquals(egp("100"), q.employeePays());
    }

    @Test
    void blockWhenExceededRejectsInsteadOfReducing() {
        SubsidyPolicy strict = with(policy("Strict", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20"),
                null, null, null, null, Set.of(), null, null, null, true);
        assertThrows(LimitExceededException.class, () -> engine.quote(request(WEDNESDAY_9AM, "0",
                new EmployeeLimits(egp("5"), null, null),
                line("a", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "100")), List.of(strict)));
    }

    @Test
    void weekdayAndTimeWindowConditions() {
        SubsidyPolicy morning = with(policy("Morning only", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20"),
                null, null, null, null, Set.of(DayOfWeek.WEDNESDAY), LocalTime.of(7, 0), LocalTime.of(11, 0), null, false);
        QuoteLine l = line("a", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "100");
        assertEquals(egp("20"), engine.quote(request(WEDNESDAY_9AM, "0", null, l), List.of(morning)).totalSubsidy());
        assertEquals(egp("0"), engine.quote(request(WEDNESDAY_9AM.withHour(15), "0", null, l), List.of(morning)).totalSubsidy());
        assertEquals(egp("0"), engine.quote(request(WEDNESDAY_9AM.plusDays(1), "0", null, l), List.of(morning)).totalSubsidy());
    }

    @Test
    void effectiveDatesAndMinimumOrderValue() {
        Instant now = WEDNESDAY_9AM.toInstant();
        QuoteLine l = line("a", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "100");
        SubsidyPolicy expired = with(policy("Expired", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20"),
                null, null, now.minusSeconds(7200), now.minusSeconds(3600), Set.of(), null, null, null, false);
        SubsidyPolicy future = with(policy("Future", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20"),
                null, null, now.plusSeconds(3600), null, Set.of(), null, null, null, false);
        SubsidyPolicy bigOrdersOnly = with(policy("Min 200", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20"),
                null, null, null, null, Set.of(), null, null, egp("200"), false);
        assertEquals(egp("0"), engine.quote(request(WEDNESDAY_9AM, "0", null, l), List.of(expired, future, bigOrdersOnly)).totalSubsidy());
    }

    @Test
    void ties_AreBrokenByTheLatestEffectiveDate() {
        Instant now = WEDNESDAY_9AM.toInstant();
        SubsidyPolicy older = with(policy("Older 10%", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "10"),
                null, null, now.minusSeconds(7200), null, Set.of(), null, null, null, false);
        SubsidyPolicy newer = with(policy("Newer 30%", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "30"),
                null, null, now.minusSeconds(3600), null, Set.of(), null, null, null, false);
        Quote q = engine.quote(request(WEDNESDAY_9AM, "0", null, line("a", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "100")), List.of(older, newer));
        assertEquals(egp("30"), q.totalSubsidy());
        assertEquals(egp("30"), engine.quote(request(WEDNESDAY_9AM, "0", null, line("a", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "100")), List.of(newer, older)).totalSubsidy());
    }

    @Test
    void inactivePoliciesAreIgnored() {
        SubsidyPolicy p = policy("Off", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20");
        SubsidyPolicy off = new SubsidyPolicy(p.id(), p.name(), p.nameAr(), p.scope(), null, p.kind(), p.value(), null, null, null, null, Set.of(), null, null, null, false, false);
        assertEquals(egp("0"), engine.quote(request(WEDNESDAY_9AM, "0", null, line("a", ServiceType.EXTERNAL_ORDER, "i", "c", "s", "100")), List.of(off)).totalSubsidy());
    }

    @Test
    void invariantItemsPlusDeliveryMinusSubsidyEqualsWhatTheEmployeePays() {
        SubsidyPolicy twenty = policy("20%", PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE, "20");
        SubsidyPolicy delivery = policy("Delivery 50%", PolicyScope.COMPANY, null, SubsidyKind.DELIVERY_FEE_PERCENTAGE, "50");
        Quote q = engine.quote(request(WEDNESDAY_9AM, "9.99", new EmployeeLimits(egp("17.77"), null, null),
                line("a", ServiceType.EXTERNAL_ORDER, "i1", "c", "s", "33.33"),
                line("b", ServiceType.EXTERNAL_ORDER, "i2", "c", "s", "41.17")), List.of(twenty, delivery));
        Money lineSubsidies = Money.sum(q.lines().stream().map(LineQuote::subsidy).toList(), Money.EGP);
        assertEquals(q.totalSubsidy(), lineSubsidies.plus(q.deliverySubsidy()));
        assertEquals(q.itemsTotal().plus(q.deliveryFee()).minus(q.totalSubsidy()), q.employeePays());
        assertTrue(q.totalSubsidy().compareTo(egp("17.77")) <= 0);
    }
}
