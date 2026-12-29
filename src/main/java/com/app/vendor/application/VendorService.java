package com.app.vendor.application;

import com.app.shared.ConflictException;
import com.app.shared.Money;
import com.app.shared.NotFoundException;
import com.app.vendor.CategoryView;
import com.app.vendor.MenuCategoryView;
import com.app.vendor.MenuItemView;
import com.app.vendor.MenuView;
import com.app.vendor.PricedItem;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import com.app.vendor.domain.MenuCategory;
import com.app.vendor.domain.MenuItem;
import com.app.vendor.domain.Vendor;
import com.app.vendor.domain.VendorRepository;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class VendorService implements VendorApi {

    private final VendorRepository repo;

    VendorService(VendorRepository repo) { this.repo = repo; }

    @Override
    public VendorView createVendor(UUID tenantId, String name, String nameAr, String nameEn, VendorType type, String description, String descriptionAr, String descriptionEn, Money deliveryFee) {
        if (repo.vendorNameExists(tenantId, name)) throw new ConflictException("A vendor with this name already exists");
        return view(repo.save(tenantId, new Vendor(UUID.randomUUID(), name.trim(), clean(nameAr), clean(nameEn), type, clean(description), clean(descriptionAr), clean(descriptionEn), deliveryFee, true, null, 30)));
    }

    @Override
    public VendorView createVendor(UUID tenantId, String name, String nameAr, String nameEn, VendorType type, String description, Money deliveryFee) {
        return createVendor(tenantId, name, nameAr, nameEn, type, description, null, null, deliveryFee);
    }

    private static String clean(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    @Override
    public void setVendorActive(UUID tenantId, UUID vendorId, boolean active) {
        Vendor v = vendor(tenantId, vendorId);
        repo.save(tenantId, new Vendor(v.id(), v.name(), v.nameAr(), v.nameEn(), v.type(), v.description(), v.descriptionAr(), v.descriptionEn(), v.deliveryFee(), active, v.phone(), v.prepMinutes()));
    }

    @Override
    public void setPrepMinutes(UUID tenantId, UUID vendorId, Integer minutes) {
        Vendor v = vendor(tenantId, vendorId);
        if (minutes != null && (minutes < 5 || minutes > 240))
            throw new com.app.shared.DomainException("Preparation time must be between 5 and 240 minutes");
        repo.save(tenantId, new Vendor(v.id(), v.name(), v.nameAr(), v.nameEn(), v.type(), v.description(), v.descriptionAr(), v.descriptionEn(), v.deliveryFee(), v.active(), v.phone(), minutes));
    }

    @Override
    public void setPhone(UUID tenantId, UUID vendorId, String phone) {
        Vendor v = vendor(tenantId, vendorId);
        String clean = phone == null ? null : phone.replaceAll("[^+0-9]", "");
        if (clean != null && !clean.isEmpty() && !clean.matches("\\+?[0-9]{7,15}")) throw new com.app.shared.DomainException("The phone number looks wrong");
        repo.save(tenantId, new Vendor(v.id(), v.name(), v.nameAr(), v.nameEn(), v.type(), v.description(), v.descriptionAr(), v.descriptionEn(), v.deliveryFee(), v.active(), clean == null || clean.isEmpty() ? null : clean, v.prepMinutes()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<VendorView> listVendors(UUID tenantId) {
        return repo.findVendors(tenantId).stream().map(VendorService::view).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<VendorView> findVendor(UUID tenantId, UUID vendorId) {
        return repo.findVendor(tenantId, vendorId).map(VendorService::view);
    }

    @Override
    @Transactional(readOnly = true)
    public MenuView getMenu(UUID tenantId, UUID vendorId) {
        Vendor v = vendor(tenantId, vendorId);
        Map<UUID, List<MenuItemView>> itemsByCategory = repo.findItems(tenantId, vendorId).stream()
                .sorted(Comparator.comparingInt(MenuItem::sortOrder).thenComparing(MenuItem::name))
                .map(VendorService::view)
                .collect(Collectors.groupingBy(MenuItemView::categoryId));
        List<MenuCategoryView> categories = repo.findCategories(tenantId, vendorId).stream()
                .sorted(Comparator.comparingInt(MenuCategory::sortOrder).thenComparing(MenuCategory::name))
                .map(c -> new MenuCategoryView(new CategoryView(c.id(), c.name(), c.nameAr(), c.nameEn()), itemsByCategory.getOrDefault(c.id(), List.of())))
                .toList();
        return new MenuView(view(v), categories);
    }

    @Override
    public CategoryView addCategory(UUID tenantId, UUID vendorId, String name, String nameAr, String nameEn) {
        vendor(tenantId, vendorId);
        int next = repo.findCategories(tenantId, vendorId).size();
        MenuCategory c = repo.save(tenantId, new MenuCategory(UUID.randomUUID(), vendorId, name.trim(), clean(nameAr), clean(nameEn), next));
        return new CategoryView(c.id(), c.name(), c.nameAr(), c.nameEn());
    }

    @Override
    public MenuItemView addItem(UUID tenantId, UUID vendorId, UUID categoryId, String name, String nameAr, String nameEn, String description, Money price, String imageUrl) {
        vendor(tenantId, vendorId);
        MenuCategory category = repo.findCategory(tenantId, categoryId).orElseThrow(() -> new NotFoundException("Category not found"));
        if (!category.vendorId().equals(vendorId)) throw new NotFoundException("Category not found");
        int next = (int) repo.findItems(tenantId, vendorId).stream().filter(i -> i.categoryId().equals(categoryId)).count();
        return view(repo.save(tenantId, new MenuItem(UUID.randomUUID(), vendorId, categoryId, name.trim(), clean(nameAr), clean(nameEn), description, price, true, next, clean(imageUrl))));
    }

    @Override
    public MenuItemView updateItem(UUID tenantId, UUID itemId, String name, String nameAr, String nameEn, Money price, Boolean available, String imageUrl) {
        MenuItem i = repo.findItem(tenantId, itemId).orElseThrow(() -> new NotFoundException("Item not found"));
        return view(repo.save(tenantId, new MenuItem(i.id(), i.vendorId(), i.categoryId(), name == null ? i.name() : name.trim(),
                nameAr == null ? i.nameAr() : clean(nameAr), nameEn == null ? i.nameEn() : clean(nameEn),
                i.description(), price == null ? i.price() : price, available == null ? i.available() : available, i.sortOrder(),
                imageUrl == null ? i.imageUrl() : clean(imageUrl))));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PricedItem> priceItems(UUID tenantId, UUID vendorId, Collection<UUID> itemIds) {
        Set<UUID> wanted = Set.copyOf(itemIds);
        List<MenuItem> found = repo.findItems(tenantId, vendorId, wanted);
        if (found.size() != wanted.size()) throw new NotFoundException("Menu item not found");
        return found.stream().map(i -> new PricedItem(i.id(), i.categoryId(), i.name(), i.price(), i.available())).toList();
    }

    private Vendor vendor(UUID tenantId, UUID vendorId) {
        return repo.findVendor(tenantId, vendorId).orElseThrow(() -> new NotFoundException("Vendor not found"));
    }

    private static VendorView view(Vendor v) { return new VendorView(v.id(), v.name(), v.nameAr(), v.nameEn(), v.type(), v.description(), v.descriptionAr(), v.descriptionEn(), v.deliveryFee(), v.active(), v.phone(), v.prepMinutes()); }

    private static MenuItemView view(MenuItem i) { return new MenuItemView(i.id(), i.categoryId(), i.name(), i.nameAr(), i.nameEn(), i.description(), i.price(), i.available(), i.imageUrl()); }
}
