package com.app.vendor;

import com.app.shared.Money;
import java.util.UUID;

public record MenuItemView(UUID id, UUID categoryId, String name, String nameAr, String nameEn, String description, Money price, boolean available) {
    public MenuItemView(UUID id, UUID categoryId, String name, String description, Money price, boolean available) {
        this(id, categoryId, name, null, null, description, price, available);
    }
}
