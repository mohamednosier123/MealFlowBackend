package com.app.vendor.infrastructure;

import com.app.shared.Money;
import com.app.vendor.VendorType;
import com.app.vendor.domain.MenuCategory;
import com.app.vendor.domain.MenuItem;
import com.app.vendor.domain.Vendor;
import com.app.vendor.domain.VendorRepository;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "vendor", name = "vendors")
class VendorEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(nullable = false) String name;
    @Column(name = "name_ar") String nameAr;
    @Column(name = "name_en") String nameEn;
    @Enumerated(EnumType.STRING) @Column(nullable = false) VendorType type;
    String description;
    @Column(name = "description_ar") String descriptionAr;
    @Column(name = "description_en") String descriptionEn;
    @Column(name = "delivery_fee", nullable = false) BigDecimal deliveryFee;
    @Column(nullable = false) boolean active;
    String phone;
    @Column(name = "prep_minutes") Integer prepMinutes;

    protected VendorEntity() {}

    static VendorEntity from(UUID tenantId, Vendor v) {
        VendorEntity e = new VendorEntity();
        e.id = v.id(); e.tenantId = tenantId; e.name = v.name(); e.nameAr = v.nameAr(); e.nameEn = v.nameEn();
        e.type = v.type(); e.description = v.description(); e.descriptionAr = v.descriptionAr(); e.descriptionEn = v.descriptionEn();
        e.deliveryFee = v.deliveryFee().amount(); e.active = v.active(); e.phone = v.phone(); e.prepMinutes = v.prepMinutes();
        return e;
    }
    Vendor toDomain() { return new Vendor(id, name, nameAr, nameEn, type, description, descriptionAr, descriptionEn, Money.of(deliveryFee, Money.EGP), active, phone, prepMinutes); }
}

@Entity
@Table(schema = "vendor", name = "menu_categories")
class CategoryEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "vendor_id", nullable = false) UUID vendorId;
    @Column(nullable = false) String name;
    @Column(name = "name_ar") String nameAr;
    @Column(name = "name_en") String nameEn;
    @Column(name = "sort_order", nullable = false) int sortOrder;

    protected CategoryEntity() {}

    static CategoryEntity from(UUID tenantId, MenuCategory c) {
        CategoryEntity e = new CategoryEntity();
        e.id = c.id(); e.tenantId = tenantId; e.vendorId = c.vendorId(); e.name = c.name();
        e.nameAr = c.nameAr(); e.nameEn = c.nameEn(); e.sortOrder = c.sortOrder();
        return e;
    }
    MenuCategory toDomain() { return new MenuCategory(id, vendorId, name, nameAr, nameEn, sortOrder); }
}

@Entity
@Table(schema = "vendor", name = "menu_items")
class ItemEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "vendor_id", nullable = false) UUID vendorId;
    @Column(name = "category_id", nullable = false) UUID categoryId;
    @Column(nullable = false) String name;
    @Column(name = "name_ar") String nameAr;
    @Column(name = "name_en") String nameEn;
    String description;
    @Column(name = "image_url") String imageUrl;
    @Column(nullable = false) BigDecimal price;
    @Column(nullable = false) boolean available;
    @Column(name = "sort_order", nullable = false) int sortOrder;

    protected ItemEntity() {}

    static ItemEntity from(UUID tenantId, MenuItem i) {
        ItemEntity e = new ItemEntity();
        e.id = i.id(); e.tenantId = tenantId; e.vendorId = i.vendorId(); e.categoryId = i.categoryId(); e.name = i.name();
        e.nameAr = i.nameAr(); e.nameEn = i.nameEn();
        e.description = i.description(); e.imageUrl = i.imageUrl(); e.price = i.price().amount(); e.available = i.available(); e.sortOrder = i.sortOrder();
        return e;
    }
    MenuItem toDomain() { return new MenuItem(id, vendorId, categoryId, name, nameAr, nameEn, description, Money.of(price, Money.EGP), available, sortOrder, imageUrl); }
}

interface SpringDataVendorRepository extends JpaRepository<VendorEntity, UUID> {
    Optional<VendorEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    List<VendorEntity> findAllByTenantIdOrderByNameAsc(UUID tenantId);
    boolean existsByTenantIdAndNameIgnoreCase(UUID tenantId, String name);
}

interface SpringDataCategoryRepository extends JpaRepository<CategoryEntity, UUID> {
    Optional<CategoryEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    List<CategoryEntity> findAllByTenantIdAndVendorId(UUID tenantId, UUID vendorId);
}

interface SpringDataItemRepository extends JpaRepository<ItemEntity, UUID> {
    Optional<ItemEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    List<ItemEntity> findAllByTenantIdAndVendorId(UUID tenantId, UUID vendorId);
    List<ItemEntity> findAllByTenantIdAndVendorIdAndIdIn(UUID tenantId, UUID vendorId, Collection<UUID> ids);
}

@Repository
class JpaVendorRepository implements VendorRepository {
    private final SpringDataVendorRepository vendors;
    private final SpringDataCategoryRepository categories;
    private final SpringDataItemRepository items;

    JpaVendorRepository(SpringDataVendorRepository vendors, SpringDataCategoryRepository categories, SpringDataItemRepository items) {
        this.vendors = vendors;
        this.categories = categories;
        this.items = items;
    }

    @Override public Vendor save(UUID t, Vendor v) { return vendors.save(VendorEntity.from(t, v)).toDomain(); }
    @Override public Optional<Vendor> findVendor(UUID t, UUID id) { return vendors.findByTenantIdAndId(t, id).map(VendorEntity::toDomain); }
    @Override public List<Vendor> findVendors(UUID t) { return vendors.findAllByTenantIdOrderByNameAsc(t).stream().map(VendorEntity::toDomain).toList(); }
    @Override public boolean vendorNameExists(UUID t, String name) { return vendors.existsByTenantIdAndNameIgnoreCase(t, name.trim()); }

    @Override public MenuCategory save(UUID t, MenuCategory c) { return categories.save(CategoryEntity.from(t, c)).toDomain(); }
    @Override public Optional<MenuCategory> findCategory(UUID t, UUID id) { return categories.findByTenantIdAndId(t, id).map(CategoryEntity::toDomain); }
    @Override public List<MenuCategory> findCategories(UUID t, UUID vendorId) { return categories.findAllByTenantIdAndVendorId(t, vendorId).stream().map(CategoryEntity::toDomain).toList(); }

    @Override public MenuItem save(UUID t, MenuItem i) { return items.save(ItemEntity.from(t, i)).toDomain(); }
    @Override public Optional<MenuItem> findItem(UUID t, UUID id) { return items.findByTenantIdAndId(t, id).map(ItemEntity::toDomain); }
    @Override public List<MenuItem> findItems(UUID t, UUID vendorId) { return items.findAllByTenantIdAndVendorId(t, vendorId).stream().map(ItemEntity::toDomain).toList(); }
    @Override public List<MenuItem> findItems(UUID t, UUID vendorId, Collection<UUID> ids) {
        return items.findAllByTenantIdAndVendorIdAndIdIn(t, vendorId, ids).stream().map(ItemEntity::toDomain).toList();
    }
}
