package com.app.vendor.domain;

import com.app.shared.DomainException;
import com.app.shared.Money;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Pure rules for choosing sizes, add-ons and options. The server is the only place a modifier price is decided. */
public final class ModifierRules {

    private ModifierRules() {}

    public record Group(UUID id, String name, boolean multi, boolean required, int minSelect, int maxSelect) {}

    public record Option(UUID id, UUID groupId, String name, Money priceDelta, boolean available) {}

    public record Resolved(Money priceDelta, String summary, List<UUID> optionIds) {}

    /**
     * Validates the chosen options against the item's groups and returns the total price delta and a readable summary.
     * Groups and options must already be in display order.
     */
    public static Resolved resolve(List<Group> groups, List<Option> options, Collection<UUID> chosen) {
        List<UUID> ids = chosen == null ? List.of() : List.copyOf(chosen);
        Set<UUID> unique = new HashSet<>(ids);
        if (unique.size() != ids.size()) throw new DomainException("MODIFIER_INVALID: the same option was chosen twice");

        Map<UUID, Option> byId = new LinkedHashMap<>();
        for (Option o : options) byId.put(o.id(), o);
        for (UUID id : unique) {
            Option o = byId.get(id);
            if (o == null) throw new DomainException("MODIFIER_INVALID: option does not belong to this item");
            if (!o.available()) throw new DomainException("MODIFIER_UNAVAILABLE: " + o.name());
        }

        Money delta = null;
        List<String> names = new ArrayList<>();
        List<UUID> ordered = new ArrayList<>();
        for (Group g : groups) {
            List<Option> picked = options.stream().filter(o -> o.groupId().equals(g.id()) && unique.contains(o.id())).toList();
            int min = g.required() ? Math.max(1, g.minSelect()) : g.minSelect();
            int max = g.multi() ? g.maxSelect() : 1;
            if (picked.size() < min) throw new DomainException("MODIFIER_REQUIRED: choose " + g.name());
            if (picked.size() > max) throw new DomainException("MODIFIER_TOO_MANY: " + g.name() + " allows at most " + max);
            for (Option o : picked) {
                delta = delta == null ? o.priceDelta() : delta.plus(o.priceDelta());
                names.add(o.name());
                ordered.add(o.id());
            }
        }
        if (ordered.size() != unique.size()) throw new DomainException("MODIFIER_INVALID: option does not belong to this item");
        return new Resolved(delta == null ? Money.zero(Money.EGP) : delta, String.join(", ", names), List.copyOf(ordered));
    }
}
