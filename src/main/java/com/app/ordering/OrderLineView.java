package com.app.ordering;

import com.app.shared.Money;
import java.util.UUID;

/** unitPrice already includes the price of the chosen options; options is a readable summary such as "Large, Extra cheese" (or null). */
public record OrderLineView(UUID itemId, String name, Money unitPrice, int quantity, Money total, String options) {
    public OrderLineView(UUID itemId, String name, Money unitPrice, int quantity, Money total) { this(itemId, name, unitPrice, quantity, total, null); }
}
