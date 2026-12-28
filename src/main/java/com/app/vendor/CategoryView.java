package com.app.vendor;

import java.util.UUID;

public record CategoryView(UUID id, String name, String nameAr, String nameEn) {
    public CategoryView(UUID id, String name) {
        this(id, name, null, null);
    }
}
