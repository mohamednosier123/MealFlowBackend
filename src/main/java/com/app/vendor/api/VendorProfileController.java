package com.app.vendor.api;

import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * One restaurant's whole file: who it is, where it is, when it opens, whether it delivers and with whom,
 * and the commercial terms the company agreed with it.
 *
 * <p>The administrator edits everything. The restaurant's own manager edits what a restaurant controls
 * (its hours, its pause, its address, its drivers, whether it delivers) and never the platform commission
 * or the settlement cycle, because those are the company's money, not the restaurant's.
 */
@RestController
@RequestMapping("/api/v1")
class VendorProfileController {

    private static final String STAFF = "hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','VENDOR_MANAGER')";
    private static final String ADMIN = "hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')";

    private final JdbcTemplate db;

    VendorProfileController(JdbcTemplate db) {
        this.db = db;
    }

    record ProfileView(UUID vendorId, String name, String nameAr, String nameEn, String type, String logoUrl,
                       String address, BigDecimal latitude, BigDecimal longitude, String managerName, String managerPhone,
                       LocalTime opensAt, LocalTime closesAt, boolean paused, String pauseReason, OffsetDateTime pausedUntil,
                       boolean openNow, boolean delivers, BigDecimal deliveryFee, String deliveryAreas, boolean ownDrivers,
                       List<UUID> driverEmployeeIds, BigDecimal commissionRate, String settlementCycle, BigDecimal minOrderAmount,
                       boolean active) {}

    record ProfileRequest(String logoUrl, @Size(max = 300) String address,
                          @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal latitude,
                          @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal longitude,
                          @Size(max = 160) String managerName, @Size(max = 32) String managerPhone,
                          LocalTime opensAt, LocalTime closesAt, Boolean delivers, @DecimalMin("0") BigDecimal deliveryFee,
                          @Size(max = 500) String deliveryAreas, Boolean ownDrivers,
                          @DecimalMin("0.0") @DecimalMax("0.5") BigDecimal commissionRate,
                          String settlementCycle, @DecimalMin("0") BigDecimal minOrderAmount,
                          String nameAr, String nameEn) {}

    record OperationsRequest(LocalTime opensAt, LocalTime closesAt, Boolean paused, @Size(max = 200) String pauseReason,
                             OffsetDateTime pausedUntil, @Size(max = 300) String address,
                             @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal latitude,
                             @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal longitude,
                             @Size(max = 160) String managerName, @Size(max = 32) String managerPhone,
                             String logoUrl, Boolean delivers, @DecimalMin("0") BigDecimal deliveryFee,
                             @Size(max = 500) String deliveryAreas, Boolean ownDrivers) {}

    record DriverRequest(@NotBlank String employeeId) {}

    @GetMapping("/vendors/{id}/profile")
    @PreAuthorize(STAFF)
    ProfileView profile(@PathVariable UUID id) {
        UUID tenant = TenantContext.require();
        assertScope(tenant, id);
        return load(tenant, id);
    }

    /** The administrator's edit: every field, including the commercial terms. */
    @PutMapping("/vendors/{id}/profile")
    @PreAuthorize(ADMIN)
    ProfileView update(@PathVariable UUID id, @Valid @RequestBody ProfileRequest r) {
        UUID tenant = TenantContext.require();
        requireVendor(tenant, id);
        if (r.settlementCycle() != null && !List.of("WEEKLY", "BIWEEKLY", "MONTHLY").contains(r.settlementCycle().toUpperCase()))
            throw new IllegalArgumentException("settlementCycle must be WEEKLY, BIWEEKLY or MONTHLY");
        if (r.opensAt() != null || r.closesAt() != null)
            db.update("insert into vendor.vendor_profiles(tenant_id,vendor_id,opens_at,closes_at) values(?,?,?,?) "
                            + "on conflict (tenant_id,vendor_id) do update set opens_at=coalesce(excluded.opens_at,vendor_profiles.opens_at), "
                            + "closes_at=coalesce(excluded.closes_at,vendor_profiles.closes_at), updated_at=now()",
                    tenant, id, r.opensAt(), r.closesAt());
        ensureProfile(tenant, id);
        db.update("""
                update vendor.vendor_profiles set
                  logo_url=coalesce(?,logo_url), address=coalesce(?,address), latitude=coalesce(?,latitude),
                  longitude=coalesce(?,longitude), manager_name=coalesce(?,manager_name), manager_phone=coalesce(?,manager_phone),
                  opens_at=coalesce(?,opens_at), closes_at=coalesce(?,closes_at), delivers=coalesce(?,delivers),
                  delivery_areas=coalesce(?,delivery_areas), own_drivers=coalesce(?,own_drivers),
                  commission_rate=coalesce(?,commission_rate), settlement_cycle=coalesce(?,settlement_cycle),
                  min_order_amount=coalesce(?,min_order_amount), updated_at=now()
                where tenant_id=? and vendor_id=?
                """, r.logoUrl(), r.address(), r.latitude(), r.longitude(), r.managerName(), r.managerPhone(),
                r.opensAt(), r.closesAt(), r.delivers(), r.deliveryAreas(), r.ownDrivers(),
                r.commissionRate(), r.settlementCycle() == null ? null : r.settlementCycle().toUpperCase(),
                r.minOrderAmount(), tenant, id);
        if (r.delivers() != null) setDelivers(tenant, id, r.delivers());
        if (r.deliveryFee() != null)
            db.update("update vendor.vendors set delivery_fee=? where tenant_id=? and id=?", r.deliveryFee(), tenant, id);
        if (r.nameAr() != null || r.nameEn() != null)
            db.update("update vendor.vendors set name_ar=coalesce(?,name_ar), name_en=coalesce(?,name_en) where tenant_id=? and id=?",
                    r.nameAr(), r.nameEn(), tenant, id);
        return load(tenant, id);
    }

    /** What the restaurant itself controls: its hours, its pause, its address, its delivery and its own drivers. */
    @PatchMapping("/vendors/{id}/profile/operations")
    @PreAuthorize(STAFF)
    ProfileView operations(@PathVariable UUID id, @Valid @RequestBody OperationsRequest r) {
        UUID tenant = TenantContext.require();
        assertScope(tenant, id);
        ensureProfile(tenant, id);
        db.update("""
                update vendor.vendor_profiles set
                  opens_at=coalesce(?,opens_at), closes_at=coalesce(?,closes_at), paused=coalesce(?,paused),
                  pause_reason=coalesce(?,pause_reason), paused_until=coalesce(?,paused_until),
                  address=coalesce(?,address), latitude=coalesce(?,latitude), longitude=coalesce(?,longitude),
                  manager_name=coalesce(?,manager_name), manager_phone=coalesce(?,manager_phone),
                  logo_url=coalesce(?,logo_url), delivery_areas=coalesce(?,delivery_areas),
                  own_drivers=coalesce(?,own_drivers), updated_at=now()
                where tenant_id=? and vendor_id=?
                """, r.opensAt(), r.closesAt(), r.paused(), r.pauseReason(), r.pausedUntil(), r.address(), r.latitude(),
                r.longitude(), r.managerName(), r.managerPhone(), r.logoUrl(), r.deliveryAreas(), r.ownDrivers(), tenant, id);
        if (r.delivers() != null) setDelivers(tenant, id, r.delivers());
        if (r.deliveryFee() != null)
            db.update("update vendor.vendors set delivery_fee=? where tenant_id=? and id=?", r.deliveryFee(), tenant, id);
        return load(tenant, id);
    }

    @GetMapping("/vendors/{id}/drivers")
    @PreAuthorize(STAFF)
    List<UUID> drivers(@PathVariable UUID id) {
        UUID tenant = TenantContext.require();
        assertScope(tenant, id);
        return db.query("select employee_id from vendor.vendor_drivers where tenant_id=? and vendor_id=? order by created_at",
                (rs, n) -> rs.getObject(1, UUID.class), tenant, id);
    }

    @PostMapping("/vendors/{id}/drivers") @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(STAFF)
    void addDriver(@PathVariable UUID id, @Valid @RequestBody DriverRequest r) {
        UUID tenant = TenantContext.require();
        assertScope(tenant, id);
        UUID employeeId;
        try {
            employeeId = UUID.fromString(r.employeeId());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("employeeId must be a UUID");
        }
        Integer isDriver = db.queryForObject("select count(*) from company.employees e join identity.user_roles ur on ur.user_id=e.user_id "
                + "where e.tenant_id=? and e.id=? and e.active and ur.role='DRIVER'", Integer.class, tenant, employeeId);
        if (isDriver == null || isDriver == 0) throw new IllegalArgumentException("That employee is not an active driver");
        db.update("insert into vendor.vendor_drivers(tenant_id,vendor_id,employee_id) values(?,?,?) on conflict do nothing",
                tenant, id, employeeId);
        db.update("update vendor.vendor_profiles set own_drivers=true, updated_at=now() where tenant_id=? and vendor_id=?", tenant, id);
    }

    @DeleteMapping("/vendors/{id}/drivers/{employeeId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(STAFF)
    void removeDriver(@PathVariable UUID id, @PathVariable UUID employeeId) {
        UUID tenant = TenantContext.require();
        assertScope(tenant, id);
        db.update("delete from vendor.vendor_drivers where tenant_id=? and vendor_id=? and employee_id=?", tenant, id, employeeId);
        Integer left = db.queryForObject("select count(*) from vendor.vendor_drivers where tenant_id=? and vendor_id=?", Integer.class, tenant, id);
        if (left == null || left == 0)
            db.update("update vendor.vendor_profiles set own_drivers=false, updated_at=now() where tenant_id=? and vendor_id=?", tenant, id);
    }

    // ---- internals

    private void ensureProfile(UUID tenant, UUID vendorId) {
        db.update("insert into vendor.vendor_profiles(tenant_id,vendor_id) values(?,?) on conflict do nothing", tenant, vendorId);
    }

    private void setDelivers(UUID tenant, UUID vendorId, boolean delivers) {
        db.update("update vendor.vendors set delivers=? where tenant_id=? and id=?", delivers, tenant, vendorId);
        ensureProfile(tenant, vendorId);
        db.update("update vendor.vendor_profiles set updated_at=now() where tenant_id=? and vendor_id=?", tenant, vendorId);
    }

    private void requireVendor(UUID tenant, UUID id) {
        Integer n = db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and id=?", Integer.class, tenant, id);
        if (n == null || n == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Vendor not found");
    }

    /** A vendor manager may only touch a restaurant he manages; an administrator may touch any of his company's. */
    private void assertScope(UUID tenant, UUID vendorId) {
        requireVendor(tenant, vendorId);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        boolean admin = auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_COMPANY_ADMIN") || a.getAuthority().equals("ROLE_SUPER_ADMIN"));
        if (admin) return;
        UUID userId = UUID.fromString(auth.getName());
        Integer manages = db.queryForObject("select count(*) from vendor.vendor_managers vm join company.employees e "
                + "on e.id=vm.employee_id and e.tenant_id=vm.tenant_id where vm.tenant_id=? and vm.vendor_id=? and e.user_id=?",
                Integer.class, tenant, vendorId, userId);
        if (manages == null || manages == 0)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This restaurant is not one you manage");
    }

    private ProfileView load(UUID tenant, UUID vendorId) {
        return db.query("""
                select v.id id, v.name name, v.name_ar name_ar, v.name_en name_en, v.type type, v.active active,
                       v.delivers delivers, v.delivery_fee delivery_fee,
                       p.logo_url logo_url, p.address address, p.latitude latitude, p.longitude longitude,
                       p.manager_name manager_name, p.manager_phone manager_phone, p.opens_at opens_at, p.closes_at closes_at,
                       coalesce(p.paused,false) paused, p.pause_reason pause_reason, p.paused_until paused_until,
                       p.delivery_areas delivery_areas, coalesce(p.own_drivers,false) own_drivers,
                       coalesce(p.commission_rate,0) commission_rate, coalesce(p.settlement_cycle,'WEEKLY') settlement_cycle,
                       coalesce(p.min_order_amount,0) min_order_amount
                  from vendor.vendors v left join vendor.vendor_profiles p on p.vendor_id=v.id and p.tenant_id=v.tenant_id
                 where v.tenant_id=? and v.id=?
                """, (rs, n) -> {
            LocalTime opens = rs.getObject("opens_at", LocalTime.class);
            LocalTime closes = rs.getObject("closes_at", LocalTime.class);
            boolean paused = rs.getBoolean("paused");
            OffsetDateTime pausedUntil = rs.getObject("paused_until", OffsetDateTime.class);
            boolean pauseActive = paused && (pausedUntil == null || pausedUntil.isAfter(OffsetDateTime.now()));
            boolean active = rs.getBoolean("active");
            boolean openNow = !pauseActive && active && withinHours(opens, closes);
            List<UUID> drivers = db.query("select employee_id from vendor.vendor_drivers where tenant_id=? and vendor_id=? order by created_at",
                    (x, m) -> x.getObject(1, UUID.class), tenant, vendorId);
            return new ProfileView(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("name_ar"),
                    rs.getString("name_en"), rs.getString("type"), rs.getString("logo_url"), rs.getString("address"),
                    rs.getBigDecimal("latitude"), rs.getBigDecimal("longitude"), rs.getString("manager_name"),
                    rs.getString("manager_phone"), opens, closes, paused, rs.getString("pause_reason"), pausedUntil,
                    openNow, rs.getBoolean("delivers"), rs.getBigDecimal("delivery_fee"), rs.getString("delivery_areas"),
                    rs.getBoolean("own_drivers"), drivers, rs.getBigDecimal("commission_rate"),
                    rs.getString("settlement_cycle"), rs.getBigDecimal("min_order_amount"), active);
        }, tenant, vendorId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Vendor not found"));
    }

    static boolean withinHours(LocalTime opens, LocalTime closes) {
        if (opens == null || closes == null) return true;
        LocalTime now = LocalTime.now(java.time.ZoneId.of("Africa/Cairo"));
        if (opens.equals(closes)) return true;
        return opens.isBefore(closes) ? !now.isBefore(opens) && !now.isAfter(closes) : !now.isBefore(opens) || !now.isAfter(closes);
    }
}
