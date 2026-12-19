package com.app.vendor;

import com.app.shared.Money;
import java.util.UUID;

/** The authoritative price and availability of an item, used by ordering. The client never sends prices. */
public record PricedItem(UUID itemId, UUID categoryId, String name, Money price, boolean available) {}
