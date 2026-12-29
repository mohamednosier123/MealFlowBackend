package com.app.vendor;

import com.app.shared.Money;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Public contract of the Vendor module. Catalogs are administrator-managed data; no external restaurant is treated as
 * integrated. Every read takes the tenant id explicitly.
 */
public interface VendorApi {
    /**
     * name is the combined display string; nameAr/nameEn and descriptionAr/descriptionEn are the two wordings a client
     * shows, either side may be null.
     */
    VendorView createVendor(UUID tenantId, String name, String nameAr, String nameEn, VendorType type, String description,
                            String descriptionAr, String descriptionEn, Money deliveryFee);
    /** The number employees can call. Null or blank removes it. */
    void setPhone(UUID tenantId, UUID vendorId, String phone);

    /** How long the restaurant needs from order to ready. Null clears it, so the app hides the line. */
    void setPrepMinutes(UUID tenantId, UUID vendorId, Integer minutes);
    void setVendorActive(UUID tenantId, UUID vendorId, boolean active);
    List<VendorView> listVendors(UUID tenantId);
    Optional<VendorView> findVendor(UUID tenantId, UUID vendorId);
    MenuView getMenu(UUID tenantId, UUID vendorId);
    CategoryView addCategory(UUID tenantId, UUID vendorId, String name, String nameAr, String nameEn);
    MenuItemView addItem(UUID tenantId, UUID vendorId, UUID categoryId, String name, String nameAr, String nameEn, String description, Money price, String imageUrl);
    /** Null arguments are left unchanged. */
    MenuItemView updateItem(UUID tenantId, UUID itemId, String name, String nameAr, String nameEn, Money price, Boolean available, String imageUrl);
    /** Fails with NOT_FOUND if any id is not an item of this vendor in this tenant. */
    List<PricedItem> priceItems(UUID tenantId, UUID vendorId, Collection<UUID> itemIds);

    /** Writes the combined strings only; callers that know both languages pass them explicitly. */
    default VendorView createVendor(UUID tenantId, String name, VendorType type, String description, Money deliveryFee) {
        return createVendor(tenantId, name, null, null, type, description, null, null, deliveryFee);
    }

    /** Keeps the two names but no per-language description. */
    default VendorView createVendor(UUID tenantId, String name, String nameAr, String nameEn, VendorType type, String description, Money deliveryFee) {
        return createVendor(tenantId, name, nameAr, nameEn, type, description, null, null, deliveryFee);
    }

    default CategoryView addCategory(UUID tenantId, UUID vendorId, String name) {
        return addCategory(tenantId, vendorId, name, null, null);
    }

    default MenuItemView addItem(UUID tenantId, UUID vendorId, UUID categoryId, String name, String description, Money price) {
        return addItem(tenantId, vendorId, categoryId, name, null, null, description, price, null);
    }

    default MenuItemView updateItem(UUID tenantId, UUID itemId, String name, Money price, Boolean available) {
        return updateItem(tenantId, itemId, name, null, null, price, available, null);
    }
}
