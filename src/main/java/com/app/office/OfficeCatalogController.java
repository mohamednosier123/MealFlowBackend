package com.app.office;

import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The catalogue (what can be bought and where it is delivered) and the company's Office Services configuration. */
@RestController
@RequestMapping("/api/v1/office")
class OfficeCatalogController {

    record SettingsView(boolean enabled, boolean payLaterEnabled, boolean payImmediatelyEnabled, String settlementPeriod, String weekStart, BigDecimal defaultCreditLimit, int expectedPrepMinutes,
                         boolean allowCashToProvider, boolean allowCreditWeek, boolean allowCreditMonth, BigDecimal platformRateCompany, BigDecimal platformRateProvider) {}
    record SettingsRequest(boolean enabled, boolean payLaterEnabled, boolean payImmediatelyEnabled, @NotBlank String settlementPeriod, String weekStart, @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal defaultCreditLimit, @Min(1) @Max(10080) Integer expectedPrepMinutes,
                         Boolean allowCashToProvider, Boolean allowCreditWeek, Boolean allowCreditMonth,
                         @DecimalMin("0.0") @DecimalMax("1.0") BigDecimal platformRateCompany, @DecimalMin("0.0") @DecimalMax("1.0") BigDecimal platformRateProvider) {}
    record LocationView(UUID id, UUID parentId, String name, String path, String kind) {}
    record LocationRequest(UUID parentId, @NotBlank @Size(max = 120) String name, @Size(max = 16) String kind, Boolean active) {}
    record CategoryView(UUID id, String name, int sortOrder) {}
    record CategoryRequest(@NotBlank @Size(max = 120) String name, Integer sortOrder, Boolean active) {}
    record ProductView(UUID id, UUID categoryId, String categoryName, String name, String description, BigDecimal price, String imageUrl, boolean available, boolean inStock, boolean madeToOrder, boolean free) {}
    record ManagedProduct(UUID id, UUID categoryId, String categoryName, String name, String description, BigDecimal price, String imageUrl, boolean available, boolean trackStock,
                          boolean madeToOrder, int stockQty, int minStock, boolean lowStock, boolean free) {}
    record ProductRequest(@NotNull UUID categoryId, @NotBlank @Size(max = 160) String name, @Size(max = 500) String description, @NotNull @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal price,
                          @Size(max = 500) String imageUrl, Boolean available, Boolean trackStock, Boolean madeToOrder, @Min(0) Integer stockQty, @Min(0) Integer minStock, Boolean free) {}
    record ProductPatch(UUID categoryId, @Size(max = 160) String name, @Size(max = 500) String description, @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal price, @Size(max = 500) String imageUrl,
                        Boolean available, Boolean trackStock, Boolean madeToOrder, @Min(0) Integer minStock, Boolean free) {}
    record StockRequest(@NotNull @Min(-100000) @Max(100000) Integer delta, @NotBlank String reason) {}
    record ProviderRequest(boolean active, List<UUID> locationIds) {}
    record ProviderView(UUID employeeId, String fullName, boolean active, List<UUID> locationIds) {}
    record CreditLimitRequest(@PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal creditLimit) {}

    private final OfficeSupport s;
    private final JdbcTemplate db;

    OfficeCatalogController(OfficeSupport s, JdbcTemplate db) { this.s = s; this.db = db; }

    // ---- settings

    @GetMapping("/settings")
    SettingsView settings(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        return view(s.settings(c.tenant()));
    }

    @PutMapping("/admin/settings")
    @Transactional
    SettingsView updateSettings(@Valid @RequestBody SettingsRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        if (!List.of("WEEKLY", "MONTHLY").contains(r.settlementPeriod())) throw new DomainException("SETTLEMENT_PERIOD_INVALID");
        DayOfWeek week = r.weekStart() == null || r.weekStart().isBlank() ? DayOfWeek.SATURDAY : DayOfWeek.valueOf(r.weekStart().toUpperCase());
        // payImmediatelyEnabled is kept in the answer so nothing breaks, but it decides nothing any more: paying on the
        // spot is CASH, and CASH is allowCashToProvider.
        boolean cashAllowed = r.allowCashToProvider() == null || r.allowCashToProvider();
        if (!r.payLaterEnabled() && !cashAllowed) throw new DomainException("PAYMENT_METHOD_REQUIRED: allow at least one way to pay");
        var old = s.settings(c.tenant());
        int prep = r.expectedPrepMinutes() == null ? old.expectedPrepMinutes() : r.expectedPrepMinutes();
        db.update("insert into office.settings(tenant_id,enabled,pay_later_enabled,pay_immediately_enabled,settlement_period,week_start,default_credit_limit,expected_prep_minutes,allow_cash_to_provider,allow_credit_week,allow_credit_month,platform_rate_company,platform_rate_provider,updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,now()) "
                + "on conflict (tenant_id) do update set enabled=excluded.enabled,pay_later_enabled=excluded.pay_later_enabled,pay_immediately_enabled=excluded.pay_immediately_enabled,"
                + "settlement_period=excluded.settlement_period,week_start=excluded.week_start,default_credit_limit=excluded.default_credit_limit,"
                + "expected_prep_minutes=excluded.expected_prep_minutes,allow_cash_to_provider=excluded.allow_cash_to_provider,"
                + "allow_credit_week=excluded.allow_credit_week,allow_credit_month=excluded.allow_credit_month,"
                + "platform_rate_company=excluded.platform_rate_company,platform_rate_provider=excluded.platform_rate_provider,updated_at=now()",
                c.tenant(), r.enabled(), r.payLaterEnabled(), r.payImmediatelyEnabled(), r.settlementPeriod(), week.name(), r.defaultCreditLimit(), prep,
                r.allowCashToProvider() == null ? old.allowCashToProvider() : r.allowCashToProvider(),
                r.allowCreditWeek() == null ? old.allowCreditWeek() : r.allowCreditWeek(),
                r.allowCreditMonth() == null ? old.allowCreditMonth() : r.allowCreditMonth(),
                r.platformRateCompany() == null ? old.platformRateCompany() : r.platformRateCompany(),
                r.platformRateProvider() == null ? old.platformRateProvider() : r.platformRateProvider());
        s.audit(c, "OFFICE_SETTINGS_CHANGED", "OFFICE_SETTINGS", c.tenant(), "{\"enabled\":" + r.enabled() + ",\"period\":\"" + r.settlementPeriod() + "\"}");
        return view(s.settings(c.tenant()));
    }

    private static SettingsView view(OfficeSupport.Settings x) {
        return new SettingsView(x.enabled(), x.payLater(), x.payImmediately(), x.period(), x.weekStart().name(), x.defaultCreditLimit(), x.expectedPrepMinutes(),
                x.allowCashToProvider(), x.allowCreditWeek(), x.allowCreditMonth(), x.platformRateCompany(), x.platformRateProvider());
    }

    // ---- locations

    @GetMapping("/locations")
    List<LocationView> locations(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        return db.query("with recursive t as (select id,parent_id,name,kind,name::text as path from office.locations where tenant_id=? and parent_id is null and active "
                        + "union all select l.id,l.parent_id,l.name,l.kind,t.path || ' / ' || l.name from office.locations l join t on l.parent_id=t.id where l.active) select id,parent_id,name,kind,path from t order by path",
                (rs, n) -> new LocationView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(5), rs.getString(4)), c.tenant());
    }

    @PostMapping("/admin/locations")
    @ResponseStatus(HttpStatus.CREATED)
    LocationView createLocation(@Valid @RequestBody LocationRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        if (r.parentId() != null) s.requireLocation(c.tenant(), r.parentId());
        UUID id = UUID.randomUUID();
        db.update("insert into office.locations(id,tenant_id,parent_id,name,kind) values (?,?,?,?,?)", id, c.tenant(), r.parentId(), r.name().trim(), r.kind() == null ? "AREA" : r.kind());
        return new LocationView(id, r.parentId(), r.name().trim(), r.name().trim(), r.kind() == null ? "AREA" : r.kind());
    }

    @PatchMapping("/admin/locations/{id}")
    void updateLocation(@PathVariable UUID id, @Valid @RequestBody LocationRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        if (db.update("update office.locations set name=?,kind=coalesce(?,kind),active=coalesce(?,active) where tenant_id=? and id=?", r.name().trim(), r.kind(), r.active(), c.tenant(), id) == 0)
            throw new NotFoundException("Location not found");
    }

    // ---- categories

    @GetMapping("/categories")
    List<CategoryView> categories(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        return db.query("select id,name,sort_order from office.categories where tenant_id=? and active order by sort_order,name", (rs, n) -> new CategoryView((UUID) rs.getObject(1), rs.getString(2), rs.getInt(3)), c.tenant());
    }

    @PostMapping("/admin/categories")
    @ResponseStatus(HttpStatus.CREATED)
    CategoryView createCategory(@Valid @RequestBody CategoryRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        UUID id = UUID.randomUUID();
        try {
            db.update("insert into office.categories(id,tenant_id,name,sort_order) values (?,?,?,?)", id, c.tenant(), r.name().trim(), r.sortOrder() == null ? 0 : r.sortOrder());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new ConflictException("CATEGORY_EXISTS: " + r.name());
        }
        return new CategoryView(id, r.name().trim(), r.sortOrder() == null ? 0 : r.sortOrder());
    }

    @PatchMapping("/admin/categories/{id}")
    void updateCategory(@PathVariable UUID id, @Valid @RequestBody CategoryRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        if (db.update("update office.categories set name=?,sort_order=coalesce(?,sort_order),active=coalesce(?,active) where tenant_id=? and id=?", r.name().trim(), r.sortOrder(), r.active(), c.tenant(), id) == 0)
            throw new NotFoundException("Category not found");
    }

    // ---- products: what employees see

    @GetMapping("/products")
    List<ProductView> products(@RequestParam(required = false) UUID categoryId, @RequestParam(required = false) String q, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        s.requireEnabled(c.tenant());
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase() + "%";
        return db.query("select p.id,p.category_id,c.name,p.name,p.description,p.price,p.image_url,p.available,(not p.track_stock or p.made_to_order or p.stock_qty > 0),p.made_to_order,p.free "
                        + "from office.products p join office.categories c on c.id=p.category_id where p.tenant_id=? and c.active and (?::uuid is null or p.category_id=?) and (?::text is null or lower(p.name) like ?) order by c.sort_order,c.name,p.name",
                (rs, n) -> new ProductView((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getString(5), OfficeSupport.money(rs.getBigDecimal(6)), rs.getString(7),
                        rs.getBoolean(8), rs.getBoolean(9), rs.getBoolean(10), rs.getBoolean(11)), c.tenant(), categoryId, categoryId, like, like);
    }

    @GetMapping("/products/{id}")
    ProductView product(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        s.requireEnabled(c.tenant());
        return products(null, null, jwt, auth).stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow(() -> new NotFoundException("Product not found"));
    }

    // ---- products: managed by the administrator or the office boy

    @GetMapping("/manage/inventory")
    List<ManagedProduct> inventory(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        return db.query("select p.id,p.category_id,c.name,p.name,p.description,p.price,p.image_url,p.available,p.track_stock,p.made_to_order,p.stock_qty,p.min_stock,p.free "
                        + "from office.products p join office.categories c on c.id=p.category_id where p.tenant_id=? order by c.sort_order,c.name,p.name",
                (rs, n) -> new ManagedProduct((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getString(5), OfficeSupport.money(rs.getBigDecimal(6)), rs.getString(7),
                        rs.getBoolean(8), rs.getBoolean(9), rs.getBoolean(10), rs.getInt(11), rs.getInt(12), rs.getBoolean(9) && !rs.getBoolean(10) && rs.getInt(11) <= rs.getInt(12), rs.getBoolean(13)), c.tenant());
    }

    @PostMapping("/manage/products")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    ManagedProduct createProduct(@Valid @RequestBody ProductRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        requireHttp(r.imageUrl());
        Integer cat = db.queryForObject("select count(*) from office.categories where tenant_id=? and id=?", Integer.class, c.tenant(), r.categoryId());
        if (cat == null || cat == 0) throw new DomainException("CATEGORY_INVALID");
        UUID id = UUID.randomUUID();
        int stock = r.stockQty() == null ? 0 : r.stockQty();
        try {
            db.update("insert into office.products(id,tenant_id,category_id,name,description,price,image_url,available,track_stock,made_to_order,stock_qty,min_stock,free) values (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    id, c.tenant(), r.categoryId(), r.name().trim(), r.description(), r.price(), r.imageUrl(), r.available() == null || r.available(),
                    r.trackStock() == null || r.trackStock(), r.madeToOrder() != null && r.madeToOrder(), stock, r.minStock() == null ? 0 : r.minStock(), r.free() != null && r.free());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new ConflictException("PRODUCT_EXISTS: " + r.name());
        }
        if (stock > 0) db.update("insert into office.inventory_transactions(id,tenant_id,product_id,delta,balance_after,reason,ref_type,by_user) values (?,?,?,?,?,'RESTOCK','PRODUCT',?)", UUID.randomUUID(), c.tenant(), id, stock, stock, c.userId());
        s.audit(c, "OFFICE_PRODUCT_CREATED", "OFFICE_PRODUCT", id, "{\"price\":\"" + r.price().toPlainString() + "\"}");
        return managed(c.tenant(), id);
    }

    @PatchMapping("/manage/products/{id}")
    @Transactional
    ManagedProduct updateProduct(@PathVariable UUID id, @Valid @RequestBody ProductPatch r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        requireHttp(r.imageUrl());
        BigDecimal oldPrice = db.query("select price from office.products where tenant_id=? and id=? for update", (rs, n) -> rs.getBigDecimal(1), c.tenant(), id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Product not found"));
        db.update("update office.products set category_id=coalesce(?,category_id),name=coalesce(?,name),description=coalesce(?,description),price=coalesce(?,price),image_url=coalesce(?,image_url),"
                        + "available=coalesce(?,available),track_stock=coalesce(?,track_stock),made_to_order=coalesce(?,made_to_order),min_stock=coalesce(?,min_stock),free=coalesce(?,free),updated_at=now() where tenant_id=? and id=?",
                r.categoryId(), r.name() == null ? null : r.name().trim(), r.description(), r.price(), r.imageUrl(), r.available(), r.trackStock(), r.madeToOrder(), r.minStock(), r.free(), c.tenant(), id);
        if (r.price() != null && r.price().compareTo(oldPrice) != 0) {
            s.audit(c, "OFFICE_PRICE_CHANGED", "OFFICE_PRODUCT", id, "{\"from\":\"" + oldPrice.toPlainString() + "\",\"to\":\"" + r.price().toPlainString() + "\"}");
        }
        return managed(c.tenant(), id);
    }

    @PostMapping("/manage/products/{id}/stock")
    @Transactional
    ManagedProduct changeStock(@PathVariable UUID id, @Valid @RequestBody StockRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        String reason = r.reason().toUpperCase();
        if (!List.of("RESTOCK", "ADJUSTMENT").contains(reason)) throw new DomainException("STOCK_REASON_INVALID");
        if (r.delta() == 0) throw new DomainException("STOCK_DELTA_ZERO");
        Integer left = db.query("update office.products set stock_qty = stock_qty + ?, updated_at=now() where tenant_id=? and id=? and stock_qty + ? >= 0 returning stock_qty",
                (rs, n) -> rs.getInt(1), r.delta(), c.tenant(), id, r.delta()).stream().findFirst().orElse(null);
        if (left == null) {
            if (db.queryForObject("select count(*) from office.products where tenant_id=? and id=?", Integer.class, c.tenant(), id) == 0) throw new NotFoundException("Product not found");
            throw new ConflictException("STOCK_NEGATIVE: stock cannot go below zero");
        }
        db.update("insert into office.inventory_transactions(id,tenant_id,product_id,delta,balance_after,reason,ref_type,by_user) values (?,?,?,?,?,?,'PRODUCT',?)", UUID.randomUUID(), c.tenant(), id, r.delta(), left, reason, c.userId());
        s.audit(c, "OFFICE_STOCK_CHANGED", "OFFICE_PRODUCT", id, "{\"delta\":" + r.delta() + ",\"reason\":\"" + reason + "\"}");
        return managed(c.tenant(), id);
    }

    private ManagedProduct managed(UUID tenant, UUID id) {
        return db.query("select p.id,p.category_id,c.name,p.name,p.description,p.price,p.image_url,p.available,p.track_stock,p.made_to_order,p.stock_qty,p.min_stock,p.free "
                        + "from office.products p join office.categories c on c.id=p.category_id where p.tenant_id=? and p.id=?",
                (rs, n) -> new ManagedProduct((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3), rs.getString(4), rs.getString(5), OfficeSupport.money(rs.getBigDecimal(6)), rs.getString(7),
                        rs.getBoolean(8), rs.getBoolean(9), rs.getBoolean(10), rs.getInt(11), rs.getInt(12), rs.getBoolean(9) && !rs.getBoolean(10) && rs.getInt(11) <= rs.getInt(12), rs.getBoolean(13)), tenant, id)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("Product not found"));
    }

    /** A product picture is a link to an image on the web (uploads are not stored by the server yet); anything else is refused. */
    private static void requireHttp(String url) {
        if (url != null && !url.isBlank() && !url.startsWith("https://") && !url.startsWith("http://")) throw new DomainException("IMAGE_URL_INVALID: use an http or https link");
    }

    // ---- providers (office boys) and credit limits

    /** Every employee who has the OFFICE_PROVIDER role, whether or not the company has switched them on yet, with the locations they cover (none = all). */
    @GetMapping("/admin/providers")
    List<ProviderView> providers(@AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        return s.company.employeesWithRole(c.tenant(), com.app.identity.Role.OFFICE_PROVIDER).stream().map(e -> {
            boolean active = db.query("select active from office.providers where tenant_id=? and employee_id=?", (rs, n) -> rs.getBoolean(1), c.tenant(), e.id()).stream().findFirst().orElse(false);
            List<UUID> scopes = db.query("select location_id from office.provider_scopes where tenant_id=? and employee_id=?", (rs, n) -> (UUID) rs.getObject(1), c.tenant(), e.id());
            return new ProviderView(e.id(), e.fullName(), active, scopes);
        }).sorted(java.util.Comparator.comparing(ProviderView::fullName)).toList();
    }

    @PutMapping("/admin/providers/{employeeId}")
    @Transactional
    ProviderView setProvider(@PathVariable UUID employeeId, @RequestBody ProviderRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        boolean hasRole = s.company.employeesWithRole(c.tenant(), com.app.identity.Role.OFFICE_PROVIDER).stream().anyMatch(e -> e.id().equals(employeeId));
        if (!hasRole) throw new ConflictException("PROVIDER_ROLE_MISSING: give this employee the OFFICE_PROVIDER role first");
        db.update("insert into office.providers(tenant_id,employee_id,active) values (?,?,?) on conflict (employee_id) do update set active=excluded.active", c.tenant(), employeeId, r.active());
        db.update("delete from office.provider_scopes where tenant_id=? and employee_id=?", c.tenant(), employeeId);
        List<UUID> locations = r.locationIds() == null ? List.of() : r.locationIds().stream().distinct().toList();
        for (UUID l : locations) {
            s.requireLocation(c.tenant(), l);
            db.update("insert into office.provider_scopes(tenant_id,employee_id,location_id) values (?,?,?)", c.tenant(), employeeId, l);
        }
        s.audit(c, "OFFICE_PROVIDER_ASSIGNED", "EMPLOYEE", employeeId, "{\"active\":" + r.active() + ",\"locations\":" + locations.size() + "}");
        String name = s.company.findEmployee(c.tenant(), employeeId).map(e -> e.fullName()).orElse("");
        return new ProviderView(employeeId, name, r.active(), locations);
    }

    @PutMapping("/admin/accounts/{employeeId}/credit-limit")
    @Transactional
    void setCreditLimit(@PathVariable UUID employeeId, @Valid @RequestBody CreditLimitRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        if (s.company.findEmployee(c.tenant(), employeeId).isEmpty()) throw new NotFoundException("Employee not found");
        db.update("insert into office.employee_accounts(tenant_id,employee_id,credit_limit) values (?,?,?) on conflict (employee_id) do update set credit_limit=excluded.credit_limit,updated_at=now()", c.tenant(), employeeId, r.creditLimit());
        s.audit(c, "OFFICE_CREDIT_LIMIT_CHANGED", "EMPLOYEE", employeeId, "{\"limit\":" + (r.creditLimit() == null ? "null" : "\"" + r.creditLimit().toPlainString() + "\"") + "}");
    }
}
