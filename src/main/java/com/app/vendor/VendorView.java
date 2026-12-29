package com.app.vendor;

import com.app.shared.Money;
import java.util.UUID;

/** nameAr and nameEn are what a client shows; name is the combined string kept for compatibility. Either may be null. */
public record VendorView(UUID id, String name, String nameAr, String nameEn, VendorType type, String description, String descriptionAr, String descriptionEn, Money deliveryFee, boolean active, String phone, Integer prepMinutes) {
    public VendorView(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active) {
        this(id, name, null, null, type, description, null, null, deliveryFee, active, null, null);
    }

    public VendorView(UUID id, String name, VendorType type, String description, Money deliveryFee, boolean active, String phone, Integer prepMinutes) {
        this(id, name, null, null, type, description, null, null, deliveryFee, active, phone, prepMinutes);
    }
}
