package com.app.vendor.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VendorRepository {
    Vendor save(UUID tenantId, Vendor vendor);
    Optional<Vendor> findVendor(UUID tenantId, UUID vendorId);
    List<Vendor> findVendors(UUID tenantId);
    boolean vendorNameExists(UUID tenantId, String name);

    MenuCategory save(UUID tenantId, MenuCategory category);
    Optional<MenuCategory> findCategory(UUID tenantId, UUID categoryId);
    List<MenuCategory> findCategories(UUID tenantId, UUID vendorId);

    MenuItem save(UUID tenantId, MenuItem item);
    Optional<MenuItem> findItem(UUID tenantId, UUID itemId);
    List<MenuItem> findItems(UUID tenantId, UUID vendorId);
    List<MenuItem> findItems(UUID tenantId, UUID vendorId, Collection<UUID> itemIds);
}
