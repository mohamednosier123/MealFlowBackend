package com.app.vendor.domain;

import com.app.shared.DomainException;
import com.app.shared.Money;
import java.util.UUID;

public record MenuItem(UUID id, UUID vendorId, UUID categoryId, String name, String description, Money price, boolean available, int sortOrder) {
    public MenuItem {
        if (name == null || name.isBlank()) throw new DomainException("Item name is required");
        if (price == null || price.isNegative()) throw new DomainException("Item price must be zero or more");
    }
}
