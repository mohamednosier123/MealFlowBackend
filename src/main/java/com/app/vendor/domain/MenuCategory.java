package com.app.vendor.domain;

import com.app.shared.DomainException;
import java.util.UUID;

public record MenuCategory(UUID id, UUID vendorId, String name, int sortOrder) {
    public MenuCategory {
        if (name == null || name.isBlank()) throw new DomainException("Category name is required");
    }
}
