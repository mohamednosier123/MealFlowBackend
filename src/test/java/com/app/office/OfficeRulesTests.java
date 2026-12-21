package com.app.office;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OfficeRulesTests {

    @Test
    void orderStatesFollowTheLifecycleAndRespectWhoMayMoveThem() {
        assertThat(OfficeRules.orderMove("PENDING", "ACCEPTED", OfficeRules.Actor.PROVIDER)).isTrue();
        assertThat(OfficeRules.orderMove("PENDING", "ACCEPTED", OfficeRules.Actor.EMPLOYEE)).isFalse();
        assertThat(OfficeRules.orderMove("PENDING", "DELIVERED", OfficeRules.Actor.ADMIN)).isFalse();
        assertThat(OfficeRules.orderMove("ACCEPTED", "CANCELLED", OfficeRules.Actor.EMPLOYEE)).isTrue();
        assertThat(OfficeRules.orderMove("PREPARING", "CANCELLED", OfficeRules.Actor.EMPLOYEE)).isFalse();
        assertThat(OfficeRules.orderMove("OUT_FOR_DELIVERY", "DELIVERED", OfficeRules.Actor.EMPLOYEE)).isTrue();
        assertThat(OfficeRules.orderMove("DELIVERED", "CANCELLED", OfficeRules.Actor.ADMIN)).isFalse();
    }

    @Test
    void aPriceIsNeverApprovedByAnyoneButTheEmployee() {
        assertThat(OfficeRules.requestMove("PRICE_PROPOSED", "APPROVED", OfficeRules.Actor.EMPLOYEE)).isTrue();
        assertThat(OfficeRules.requestMove("PRICE_PROPOSED", "APPROVED", OfficeRules.Actor.PROVIDER)).isFalse();
        assertThat(OfficeRules.requestMove("PRICE_PROPOSED", "APPROVED", OfficeRules.Actor.ADMIN)).isFalse();
        assertThat(OfficeRules.requestMove("UNDER_REVIEW", "PURCHASING", OfficeRules.Actor.PROVIDER)).isFalse();
        assertThat(OfficeRules.requestMove("PURCHASING", "PRICE_PROPOSED", OfficeRules.Actor.PROVIDER)).isTrue();
        assertThat(OfficeRules.requestMove("PURCHASING", "DELIVERED", OfficeRules.Actor.PROVIDER)).isFalse();
    }

    @Test
    void paymentsFillTheOldestChargesFirstAndNeverMoreThanIsOwed() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        var owed = List.of(new OfficeRules.Outstanding(a, new BigDecimal("10")), new OfficeRules.Outstanding(b, new BigDecimal("20")), new OfficeRules.Outstanding(c, new BigDecimal("5")));
        var parts = OfficeRules.allocate(new BigDecimal("25"), owed);
        assertThat(parts).hasSize(2);
        assertThat(parts.get(0).amount()).isEqualByComparingTo("10");
        assertThat(parts.get(1).amount()).isEqualByComparingTo("15");
        assertThatThrownBy(() -> OfficeRules.allocate(new BigDecimal("36"), owed)).hasMessage("PAYMENT_EXCEEDS_OUTSTANDING");
    }

    @Test
    void weeksStartOnTheConfiguredDayAndMonthsAreCalendarMonths() {
        var week = OfficeRules.period("WEEKLY", DayOfWeek.SATURDAY, LocalDate.of(2026, 12, 20));
        assertThat(week.start()).isEqualTo(LocalDate.of(2026, 12, 19));
        assertThat(week.end()).isEqualTo(LocalDate.of(2026, 12, 25));
        var month = OfficeRules.period("MONTHLY", DayOfWeek.SATURDAY, LocalDate.of(2026, 2, 10));
        assertThat(month.start()).isEqualTo(LocalDate.of(2026, 2, 1));
        assertThat(month.end()).isEqualTo(LocalDate.of(2026, 2, 28));
    }
}
