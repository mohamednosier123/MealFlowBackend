package com.app.ai.domain;

import com.app.shared.Money;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** What the assistant is allowed to talk about: the real vendors, items and prices of the company. It never invents any. */
public record Catalog(List<Vendor> vendors) {

    public record Item(UUID vendorId, UUID itemId, String name, Money price, boolean available) {}

    public record Vendor(UUID id, String name, Money deliveryFee, List<Item> items) {}

    private static final Set<String> NOISE = Set.of("with", "and", "the", "plate", "fresh", "of", "من", "مع", "ال");

    public Optional<Item> item(UUID itemId) {
        return vendors.stream().flatMap(v -> v.items().stream()).filter(i -> i.itemId().equals(itemId)).findFirst();
    }

    public Optional<Vendor> vendor(UUID id) { return vendors.stream().filter(v -> v.id().equals(id)).findFirst(); }

    /** Canonical words that appear in item names (so new Arabic dishes entered by an administrator are understood too). */
    public Set<String> itemKeys() {
        Set<String> keys = new HashSet<>();
        for (Vendor v : vendors) for (Item i : v.items()) keys.addAll(keysOf(i.name()));
        return keys;
    }

    public static Set<String> keysOf(String name) {
        Set<String> keys = new HashSet<>();
        for (String t : ArabicText.tokens(name)) {
            String k = Synonyms.canon(t);
            if (k.length() >= 3 && !NOISE.contains(k) && !Synonyms.number(k).isPresent()) {
                keys.add(k);
                keys.addAll(Synonyms.implied(k));
            }
        }
        return keys;
    }
}
