package com.app.ai.domain;

import com.app.ai.domain.AssistantNlu.RequestedItem;
import com.app.ai.domain.Catalog.Item;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Finds the real menu item a person means. Every word they typed must be covered by the item; ties go to the closest, available, cheapest. */
public final class ItemMatcher {

    private ItemMatcher() {}

    public static Optional<Item> match(RequestedItem wanted, List<Item> candidates) {
        return candidates.stream()
                .filter(i -> Catalog.keysOf(i.name()).containsAll(wanted.keys()))
                .min(Comparator.comparing((Item i) -> !i.available())
                        .thenComparingInt((Item i) -> Catalog.keysOf(i.name()).size())
                        .thenComparing(i -> i.price().amount())
                        .thenComparing(Item::name));
    }

    public static boolean covers(Set<String> itemKeys, List<String> wantedKeys) { return itemKeys.containsAll(wantedKeys); }
}
