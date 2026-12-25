package com.app.vendor.domain;

import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.vendor.VendorType;
import java.util.Objects;
import java.util.UUID;

/**
 * A catalog vendor. "name" is the combined display name kept for anything that reads a single string; nameAr and nameEn are
 * the two names the app picks between, so an Arabic screen shows the Arabic name and a Latin brand name stays Latin.
 */
public record Vendor(UUID id, String name, String nameAr, String nameEn, VendorType type, String description, Money deliveryFee, boolean active, String phone) {
    public Vendor(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active) {
        this(id, name, null, null, type, description, deliveryFee, active, null);
    }

    public Vendor(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active, String phone) {
        this(id, name, null, null, type, description, deliveryFee, active, phone);
    }

    public Vendor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(deliveryFee, "deliveryFee");
        if (name == null || name.isBlank()) throw new DomainException("Vendor name is required");
        if (deliveryFee.isNegative()) throw new DomainException("Delivery fee cannot be negative");
    }
}
