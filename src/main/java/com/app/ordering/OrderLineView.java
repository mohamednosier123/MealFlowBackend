package com.app.ordering;

import com.app.shared.Money;
import java.util.UUID;

/** unitPrice already includes the price of the chosen options; options is a readable summary such as "Large, Extra cheese" (or null). */
public record OrderLineView(UUID itemId, String name, Money unitPrice, int quantity, Money total, String options, java.util.List<UUID> optionIds) {
    public OrderLineView {
        optionIds = optionIds == null ? java.util.List.of() : java.util.List.copyOf(optionIds);
    }

    public OrderLineView(UUID itemId, String name, Money unitPrice, int quantity, Money total, String options) { this(itemId, name, unitPrice, quantity, total, options, java.util.List.of()); }

    public OrderLineView(UUID itemId, String name, Money unitPrice, int quantity, Money total) { this(itemId, name, unitPrice, quantity, total, null, java.util.List.of()); }
}
