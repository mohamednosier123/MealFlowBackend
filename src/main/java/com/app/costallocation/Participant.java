package com.app.costallocation;

import com.app.shared.DomainException;
import com.app.shared.Money;
import java.util.Objects;
import java.util.UUID;

/** One person's part of an order: what they chose (before shared amounts) and how many units. */
public record Participant(UUID id, Money itemsTotal, int quantity) {
    public Participant {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(itemsTotal, "itemsTotal");
        if (itemsTotal.isNegative()) throw new DomainException("Items total cannot be negative");
        if (quantity < 0) throw new DomainException("Quantity cannot be negative");
    }
}
