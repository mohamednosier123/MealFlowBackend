package com.app.vendor.domain;

import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.vendor.VendorType;
import java.util.Objects;
import java.util.UUID;

/**
 * descriptionAr and descriptionEn are the two descriptions a client picks between, the same rule as the names.
 * A catalog vendor. "name" is the combined display name kept for anything that reads a single string; nameAr and nameEn are
 * the two names the app picks between, so an Arabic screen shows the Arabic name and a Latin brand name stays Latin.
 */
public record Vendor(UUID id, String name, String nameAr, String nameEn, VendorType type, String description, String descriptionAr, String descriptionEn, Money deliveryFee, boolean active, String phone, Integer prepMinutes) {
    public Vendor(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active) {
        this(id, name, null, null, type, description, null, null, deliveryFee, active, null, null);
    }

    public Vendor(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active, String phone, Integer prepMinutes) {
        this(id, name, null, null, type, description, null, null, deliveryFee, active, phone, prepMinutes);
    }

    public Vendor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(deliveryFee, "deliveryFee");
        if (name == null || name.isBlank()) throw new DomainException("Vendor name is required");
        if (deliveryFee.isNegative()) throw new DomainException("Delivery fee cannot be negative");
    }
}
