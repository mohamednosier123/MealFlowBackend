package com.app.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.vendor.domain.ModifierRules;
import com.app.vendor.domain.ModifierRules.Group;
import com.app.vendor.domain.ModifierRules.Option;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ModifierRulesTests {

    private final UUID size = UUID.randomUUID(), extras = UUID.randomUUID();
    private final UUID small = UUID.randomUUID(), large = UUID.randomUUID(), cheese = UUID.randomUUID(), egg = UUID.randomUUID(),
            pickles = UUID.randomUUID(), soldOut = UUID.randomUUID();
    private final List<Group> groups = List.of(new Group(size, "Size", false, true, 1, 1), new Group(extras, "Extras", true, false, 0, 2));
    private final List<Option> options = List.of(
            new Option(small, size, "Small", Money.egp("0"), true), new Option(large, size, "Large", Money.egp("15"), true),
            new Option(cheese, extras, "Extra cheese", Money.egp("5"), true), new Option(egg, extras, "Egg", Money.egp("7.50"), true),
            new Option(pickles, extras, "Pickles", Money.egp("0"), true), new Option(soldOut, extras, "Sold out", Money.egp("3"), false));

    @Test
    void sumsDeltasAndSummarisesInGroupOrder() {
        var r = ModifierRules.resolve(groups, options, List.of(cheese, large));
        assertThat(r.priceDelta().amount()).isEqualByComparingTo(new BigDecimal("20"));
        assertThat(r.summary()).isEqualTo("Large, Extra cheese");
    }

    @Test
    void requiredGroupMustBeChosen() {
        assertThatThrownBy(() -> ModifierRules.resolve(groups, options, List.of())).isInstanceOf(DomainException.class).hasMessageContaining("MODIFIER_REQUIRED");
    }

    @Test
    void singleChoiceAndMaximumAreEnforced() {
        assertThatThrownBy(() -> ModifierRules.resolve(groups, options, List.of(small, large))).hasMessageContaining("MODIFIER_TOO_MANY");
        assertThatThrownBy(() -> ModifierRules.resolve(groups, options, List.of(small, cheese, egg, pickles))).hasMessageContaining("MODIFIER_TOO_MANY");
    }

    @Test
    void unavailableForeignAndDuplicateOptionsAreRejected() {
        assertThatThrownBy(() -> ModifierRules.resolve(groups, options, List.of(small, soldOut))).hasMessageContaining("MODIFIER_UNAVAILABLE");
        assertThatThrownBy(() -> ModifierRules.resolve(groups, options, List.of(small, UUID.randomUUID()))).hasMessageContaining("MODIFIER_INVALID");
        assertThatThrownBy(() -> ModifierRules.resolve(groups, options, List.of(small, small))).hasMessageContaining("twice");
    }

    @Test
    void itemWithoutOptionsHasNoDelta() {
        var r = ModifierRules.resolve(List.of(), List.of(), null);
        assertThat(r.priceDelta().amount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(r.summary()).isEmpty();
    }
}
