package com.app.ordering;

import java.util.UUID;

import java.util.List;

/** One requested line. optionIds are the chosen sizes/add-ons; their prices are decided by the server, never sent by the client. */
public record OrderLineInput(UUID itemId, int quantity, List<UUID> optionIds) {
    public OrderLineInput {
        optionIds = optionIds == null ? List.of() : List.copyOf(optionIds);
    }

    public OrderLineInput(UUID itemId, int quantity) { this(itemId, quantity, List.of()); }
}
