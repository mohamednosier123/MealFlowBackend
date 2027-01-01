package com.app.vendor.api;

import com.app.shared.Money;
import com.app.shared.TenantContext;
import com.app.shared.web.MoneyDto;
import com.app.vendor.CategoryView;
import com.app.vendor.MenuCategoryView;
import com.app.vendor.MenuItemView;
import com.app.vendor.MenuView;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class VendorController {

    private static final String MANAGERS = "hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER')";

    record VendorResponse(UUID id, String name, String nameAr, String nameEn, VendorType type, String description, String descriptionAr, String descriptionEn, MoneyDto deliveryFee, boolean active, String phone, Integer prepMinutes) {}
    record ItemResponse(UUID id, UUID categoryId, String name, String nameAr, String nameEn, String description, MoneyDto price, boolean available, String imageUrl) {}
    record CategoryResponse(UUID id, String name, String nameAr, String nameEn, List<ItemResponse> items) {}
    record MenuResponse(VendorResponse vendor, List<CategoryResponse> categories) {}

    record CreateVendorRequest(@NotBlank String name, String nameAr, String nameEn, @NotNull VendorType type, String description, String descriptionAr, String descriptionEn, @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal deliveryFee, String phone) {}
    record PhoneRequest(String phone) {}
    record CreateCategoryRequest(@NotBlank String name, String nameAr, String nameEn) {}
    record CreateItemRequest(@NotNull UUID categoryId, @NotBlank String name, String nameAr, String nameEn, String description, @NotNull @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal price, String imageUrl) {}
    /** imageUrl is a public link to the picture; blank clears it. */
    record UpdateItemRequest(String name, String nameAr, String nameEn, @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal price, Boolean available, String imageUrl) {}
    record ActiveRequest(boolean active) {}
    record ManagerRequest(@jakarta.validation.constraints.NotNull UUID employeeId) {}
    record ManagerView(UUID employeeId, String fullName) {}

    private final VendorApi vendors;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    VendorController(VendorApi vendors, org.springframework.jdbc.core.JdbcTemplate db) { this.vendors = vendors; this.db = db; }

    /**
     * The suppliers an employee may order from. A gift shop is a supplier for an occasion campaign, not a restaurant, so it is only
     * listed when the caller asks for that type (or for all of them).
     */
    /**
     * A manager sees only the vendors they run. A restaurant manager seeing another restaurant's menu and prices is not
     * a view we offer; the company admin sees the whole company.
     */
    /**
     * A vendor manager works his own suppliers and nobody else's. Every write below goes through here: the role alone
     * was enough before, so one restaurant could open and close another one's switch.
     */
    private void requireMine(UUID id) {
        java.util.Set<UUID> mine = myVendorsOrNull(TenantContext.require());
        if (mine != null && !mine.contains(id))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,
                    "NOT_ALLOWED: this supplier is not yours");
    }

    private java.util.Set<UUID> myVendorsOrNull(UUID tenant) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities().stream().noneMatch(a -> "ROLE_VENDOR_MANAGER".equals(a.getAuthority()))) return null;
        if (auth.getAuthorities().stream().anyMatch(a -> "ROLE_COMPANY_ADMIN".equals(a.getAuthority()))) return null;
        UUID employee = db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, UUID.fromString(auth.getName())).stream().findFirst().orElse(null);
        if (employee == null) return java.util.Set.of();
        return new java.util.HashSet<>(db.query("select vendor_id from vendor.vendor_managers where tenant_id=? and employee_id=?",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, employee));
    }

    /** A driver does not browse the suppliers: he is sent an order, he does not choose where it came from. */
    @GetMapping("/vendors")
    @PreAuthorize("!hasRole('DRIVER')")
    List<VendorResponse> list(@org.springframework.web.bind.annotation.RequestParam(required = false) String type) {
        UUID tenant = TenantContext.require();
        List<VendorView> all = vendors.listVendors(tenant);
        java.util.Set<UUID> mine = myVendorsOrNull(tenant);
        if (mine != null) {
            List<VendorView> restricted = all.stream().filter(v -> mine.contains(v.id())).toList();
            if (type != null && !type.isBlank() && !type.equalsIgnoreCase("ALL")) {
                try {
                    VendorType wanted = VendorType.valueOf(type.trim().toUpperCase());
                    return restricted.stream().filter(v -> v.type() == wanted).map(VendorController::vendor).toList();
                } catch (IllegalArgumentException e) {
                    throw new com.app.shared.DomainException("VENDOR_TYPE_INVALID: " + type);
                }
            }
            return restricted.stream().map(VendorController::vendor).toList();
        }
        if (type != null && !type.isBlank()) {
            if (type.equalsIgnoreCase("ALL")) return all.stream().map(VendorController::vendor).toList();
            VendorType wanted;
            try {
                wanted = VendorType.valueOf(type.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new com.app.shared.DomainException("VENDOR_TYPE_INVALID: " + type);
            }
            return all.stream().filter(v -> v.type() == wanted).map(VendorController::vendor).toList();
        }
        return all.stream().filter(v -> v.type() != VendorType.GIFT_SHOP).map(VendorController::vendor).toList();
    }

    @GetMapping("/vendors/{id}/menu")
    MenuResponse menu(@PathVariable UUID id) {
        requireMine(TenantContext.require(), id);
        MenuView m = vendors.getMenu(TenantContext.require(), id);
        return new MenuResponse(vendor(m.vendor()), m.categories().stream().map(VendorController::category).toList());
    }

    @PostMapping("/vendors")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    VendorResponse create(@Valid @RequestBody CreateVendorRequest r) {
        UUID tenant = TenantContext.require();
        // Checked before anything is written: a refused number must not leave a supplier behind without one.
        if (r.phone() != null && !r.phone().isBlank()) requireFreePhone(tenant, r.phone(), null);
        VendorView created = vendors.createVendor(tenant, r.name(), r.nameAr(), r.nameEn(), r.type(), r.description(), r.descriptionAr(), r.descriptionEn(), Money.of(r.deliveryFee() == null ? BigDecimal.ZERO : r.deliveryFee(), Money.EGP));
        if (r.phone() != null && !r.phone().isBlank()) vendors.setPhone(tenant, created.id(), r.phone());
        return vendor(vendors.findVendor(tenant, created.id()).orElse(created));
    }

    @PatchMapping("/vendors/{id}/phone")
    @PreAuthorize(MANAGERS)
    void setPhone(@PathVariable UUID id, @RequestBody PhoneRequest r) {
        requireMine(id);
        UUID tenant = TenantContext.require();
        requireFreePhone(tenant, r.phone(), id);
        vendors.setPhone(tenant, id, r.phone());
    }

    /**
     * One phone number, one supplier: two entries for the same shop split its menu and its orders in half. The same
     * number on the vendor being edited is not a duplicate of itself.
     */
    private void requireFreePhone(UUID tenant, String phone, UUID selfId) {
        if (phone == null || phone.isBlank()) return;
        Integer used = db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and phone=? and (?::uuid is null or id<>?::uuid)",
                Integer.class, tenant, phone.trim(), selfId, selfId);
        if (used != null && used > 0) throw new com.app.shared.DomainException("PHONE_ALREADY_USED: " + phone.trim() + " belongs to another supplier");
    }

    record PrepMinutesRequest(Integer minutes) {}

    @PatchMapping("/vendors/{id}/prep-minutes")
    @PreAuthorize(MANAGERS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void prepMinutes(@PathVariable UUID id, @RequestBody PrepMinutesRequest r) {
        requireMine(id);
        vendors.setPrepMinutes(TenantContext.require(), id, r.minutes());
    }

    record DeliversRequest(boolean delivers) {}
    record DeliversView(UUID vendorId, boolean delivers) {}

    /** Who delivers is the restaurant's own setting: its own drivers keep the fee, otherwise the order goes to ours. */
    @GetMapping("/vendors/{id}/delivers")
    @PreAuthorize(MANAGERS)
    DeliversView delivers(@PathVariable UUID id) {
        Boolean delivers = db.query("select delivers from vendor.vendors where tenant_id=? and id=?",
                (rs, n) -> rs.getBoolean(1), TenantContext.require(), id).stream().findFirst()
                .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND, "Vendor not found"));
        return new DeliversView(id, delivers);
    }

    @PatchMapping("/vendors/{id}/delivers")
    @PreAuthorize(MANAGERS)
    DeliversView setDelivers(@PathVariable UUID id, @RequestBody DeliversRequest r) {
        requireMine(id);
        int changed = db.update("update vendor.vendors set delivers=? where tenant_id=? and id=?",
                r.delivers(), TenantContext.require(), id);
        if (changed == 0) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"Vendor not found");
        return new DeliversView(id, r.delivers());
    }

    @PatchMapping("/vendors/{id}/active")
    @PreAuthorize(MANAGERS)
    void setActive(@PathVariable UUID id, @RequestBody ActiveRequest r) {
        requireMine(id);
        vendors.setVendorActive(TenantContext.require(), id, r.active());
    }

    /** Links a vendor manager to a restaurant, which is what scopes their order list on the server. */
    @PostMapping("/vendors/{id}/managers")
    @PreAuthorize(MANAGERS)
    @ResponseStatus(HttpStatus.CREATED)
    void addManager(@PathVariable UUID id, @RequestBody ManagerRequest r) {
        requireMine(id);
        // Only someone who actually holds the restaurant manager role can be put in charge of a restaurant.
        Integer has = db.queryForObject(
                "select count(*) from identity.user_roles ur join company.employees e on e.user_id = ur.user_id and e.tenant_id = ? where e.id = ? and ur.role = 'VENDOR_MANAGER'",
                Integer.class, TenantContext.require(), r.employeeId());
        if (has == null || has == 0) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "That employee is not a restaurant manager. Give them the role first.");
        }
        db.update("insert into vendor.vendor_managers(tenant_id, employee_id, vendor_id) values(?,?,?) on conflict do nothing",
                TenantContext.require(), r.employeeId(), id);
    }

    @GetMapping("/vendors/{id}/managers")
    List<ManagerView> managers(@PathVariable UUID id) {
        return db.query("select m.employee_id, e.full_name from vendor.vendor_managers m join company.employees e on e.id=m.employee_id and e.tenant_id=m.tenant_id where m.tenant_id=? and m.vendor_id=?",
                (rs, n) -> new ManagerView(rs.getObject(1, UUID.class), rs.getString(2)), TenantContext.require(), id);
    }

    @DeleteMapping("/vendors/{id}/managers/{employeeId}")
    @PreAuthorize(MANAGERS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeManager(@PathVariable UUID id, @PathVariable UUID employeeId) {
        requireMine(id);
        db.update("delete from vendor.vendor_managers where tenant_id=? and vendor_id=? and employee_id=?",
                TenantContext.require(), id, employeeId);
    }

    @PostMapping("/vendors/{id}/categories")
    @PreAuthorize(MANAGERS)
    @ResponseStatus(HttpStatus.CREATED)
    CategoryResponse addCategory(@PathVariable UUID id, @Valid @RequestBody CreateCategoryRequest r) {
        CategoryView c = vendors.addCategory(TenantContext.require(), id, r.name(), r.nameAr(), r.nameEn());
        return new CategoryResponse(c.id(), c.name(), c.nameAr(), c.nameEn(), List.of());
    }

    @PostMapping("/vendors/{id}/items")
    @PreAuthorize(MANAGERS)
    @ResponseStatus(HttpStatus.CREATED)
    ItemResponse addItem(@PathVariable UUID id, @Valid @RequestBody CreateItemRequest r) {
        return item(vendors.addItem(TenantContext.require(), id, r.categoryId(), r.name(), r.nameAr(), r.nameEn(), r.description(), Money.of(r.price(), Money.EGP), r.imageUrl()));
    }

    @PatchMapping("/menu-items/{itemId}")
    @PreAuthorize(MANAGERS)
    ItemResponse updateItem(@PathVariable UUID itemId, @Valid @RequestBody UpdateItemRequest r) {
        return item(vendors.updateItem(TenantContext.require(), itemId, r.name(), r.nameAr(), r.nameEn(), r.price() == null ? null : Money.of(r.price(), Money.EGP), r.available(), r.imageUrl()));
    }

    private static VendorResponse vendor(VendorView v) {
        return new VendorResponse(v.id(), v.name(), v.nameAr(), v.nameEn(), v.type(), v.description(), v.descriptionAr(), v.descriptionEn(), MoneyDto.of(v.deliveryFee()), v.active(), v.phone(), v.prepMinutes());
    }

    private static ItemResponse item(MenuItemView i) {
        return new ItemResponse(i.id(), i.categoryId(), i.name(), i.nameAr(), i.nameEn(), i.description(), MoneyDto.of(i.price()), i.available(), i.imageUrl());
    }

    private static CategoryResponse category(MenuCategoryView c) {
        return new CategoryResponse(c.category().id(), c.category().name(), c.category().nameAr(), c.category().nameEn(), c.items().stream().map(VendorController::item).toList());
    }

    /** A vendor manager may only open their own vendors; everyone else is unaffected. */
    private void requireMine(UUID tenant, UUID vendorId) {
        java.util.Set<UUID> mine = myVendorsOrNull(tenant);
        if (mine != null && !mine.contains(vendorId)) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND, "Vendor not found");
        }
    }
}
