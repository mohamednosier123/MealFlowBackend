package com.app.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The five kinds of settlement, and which source each one collects. A meal, a box of supplies, a repair, a gift and a catered event. */
class SettlementKindTests {

    @Test void a_restaurant_is_settled_for_its_meals_order_and_shared_order() {
        assertThat(SettlementKind.ofSource("ORDER")).isEqualTo(SettlementKind.ORDERS);
        assertThat(SettlementKind.ofSource("GROUP")).isEqualTo(SettlementKind.ORDERS);
    }

    @Test void every_other_source_has_its_own_kind() {
        assertThat(SettlementKind.ofSource("SUPPLIES")).isEqualTo(SettlementKind.SUPPLIES);
        assertThat(SettlementKind.ofSource("MAINTENANCE")).isEqualTo(SettlementKind.MAINTENANCE);
        assertThat(SettlementKind.ofSource("GIFT")).isEqualTo(SettlementKind.GIFTS);
        assertThat(SettlementKind.ofSource("CATERING")).isEqualTo(SettlementKind.CATERING);
    }

    @Test void a_source_nothing_knows_is_refused_rather_than_filed_as_meals() {
        assertThatThrownBy(() -> SettlementKind.ofSource("SALARY")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void a_request_without_a_kind_is_the_restaurant_meals_it_always_was() {
        assertThat(SettlementKind.parse(null)).isEqualTo(SettlementKind.ORDERS);
        assertThat(SettlementKind.parse("  ")).isEqualTo(SettlementKind.ORDERS);
        assertThat(SettlementKind.parse("orders")).isEqualTo(SettlementKind.ORDERS);
    }

    @Test void a_kind_that_does_not_exist_is_refused_with_its_code() {
        assertThatThrownBy(() -> SettlementKind.parse("SALARIES"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SETTLEMENT_KIND_INVALID");
    }

    @Test void only_the_kinds_built_from_a_period_are_collected_by_hand() {
        assertThat(SettlementKind.ORDERS.periodBased()).isTrue();
        assertThat(SettlementKind.MAINTENANCE.periodBased()).isTrue();
        assertThat(SettlementKind.SUPPLIES.periodBased()).isTrue();
        // A gift campaign and a catered event are billed by their own flow, at the total that was approved there.
        assertThat(SettlementKind.GIFTS.periodBased()).isFalse();
        assertThat(SettlementKind.CATERING.periodBased()).isFalse();
    }
}
