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
    /** name is the combined display string; nameAr and nameEn are the two names a client shows, either may be null. */
    VendorView createVendor(UUID tenantId, String name, String nameAr, String nameEn, VendorType type, String description, Money deliveryFee);
    /** The number employees can call. Null or blank removes it. */
    void setPhone(UUID tenantId, UUID vendorId, String phone);
    void setVendorActive(UUID tenantId, UUID vendorId, boolean active);
    List<VendorView> listVendors(UUID tenantId);
    Optional<VendorView> findVendor(UUID tenantId, UUID vendorId);
    MenuView getMenu(UUID tenantId, UUID vendorId);
    CategoryView addCategory(UUID tenantId, UUID vendorId, String name, String nameAr, String nameEn);
    MenuItemView addItem(UUID tenantId, UUID vendorId, UUID categoryId, String name, String nameAr, String nameEn, String description, Money price);
    /** Null arguments are left unchanged. */
    MenuItemView updateItem(UUID tenantId, UUID itemId, String name, String nameAr, String nameEn, Money price, Boolean available);
    /** Fails with NOT_FOUND if any id is not an item of this vendor in this tenant. */
    List<PricedItem> priceItems(UUID tenantId, UUID vendorId, Collection<UUID> itemIds);
}
