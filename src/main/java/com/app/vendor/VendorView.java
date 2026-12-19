package com.app.vendor;

import com.app.shared.Money;
import java.util.UUID;

public record VendorView(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active, String phone) {
    public VendorView(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active) {
        this(id, name, type, description, deliveryFee, active, null);
    }
}
