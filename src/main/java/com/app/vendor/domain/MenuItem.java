package com.app.vendor.domain;

import com.app.shared.DomainException;
import com.app.shared.Money;
import java.util.UUID;

/** imageUrl is a public URL of the picture; the bytes live in object storage, never in this row. */
public record MenuItem(UUID id, UUID vendorId, UUID categoryId, String name, String nameAr, String nameEn, String description, Money price, boolean available, int sortOrder, String imageUrl) {
    public MenuItem(UUID id, UUID vendorId, UUID categoryId, String name, String nameAr, String nameEn, String description, Money price, boolean available, int sortOrder) {
        this(id, vendorId, categoryId, name, nameAr, nameEn, description, price, available, sortOrder, null);
    }

    public MenuItem(UUID id, UUID vendorId, UUID categoryId, String name, String description, Money price, boolean available, int sortOrder) {
        this(id, vendorId, categoryId, name, null, null, description, price, available, sortOrder, null);
    }

    public MenuItem {
        if (name == null || name.isBlank()) throw new DomainException("Item name is required");
        if (price == null || price.isNegative()) throw new DomainException("Item price must be zero or more");
    }
}
