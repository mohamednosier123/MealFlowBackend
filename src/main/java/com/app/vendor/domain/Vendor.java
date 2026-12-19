package com.app.vendor.domain;

import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.vendor.VendorType;
import java.util.Objects;
import java.util.UUID;

public record Vendor(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active, String phone) {
    public Vendor(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active) {
        this(id, name, type, description, deliveryFee, active, null);
    }

    public Vendor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(deliveryFee, "deliveryFee");
        if (name == null || name.isBlank()) throw new DomainException("Vendor name is required");
        if (deliveryFee.isNegative()) throw new DomainException("Delivery fee cannot be negative");
    }
}
