package com.app.gifts;

import com.app.audit.AuditService;
import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.identity.Role;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.TenantContext;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** What every gifts endpoint needs: who is calling, the platform's margin, who receives a campaign, and how people are told. */
@Component
class GiftsSupport {

    record Caller(UUID tenant, UUID userId, UUID employeeId, Set<String> roles) {
        boolean admin() { return roles.contains("COMPANY_ADMIN") || roles.contains("SUPER_ADMIN"); }
        boolean superAdmin() { return roles.contains("SUPER_ADMIN"); }
        boolean provider() { return roles.contains("OFFICE_PROVIDER"); }
        /** Runs a service for the company (gifts, cleaning, pantry, maintenance) without the budget: approves no money. */
        boolean coordinator() { return roles.contains("SERVICE_COORDINATOR"); }
        GiftRules.Actor actor() { return admin() || coordinator() ? GiftRules.Actor.ADMIN : GiftRules.Actor.PROVIDER; }
    }

    final JdbcTemplate db;
    final CompanyApi company;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final ZoneId zone;
    private final BigDecimal defaultMarginRate;

    GiftsSupport(JdbcTemplate db, CompanyApi company, AuditService audit, ApplicationEventPublisher events,
                 @Value("${app.business-zone:Africa/Cairo}") String zone, @Value("${app.gifts.margin-rate:0.08}") BigDecimal defaultMarginRate) {
        this.db = db;
        this.company = company;
        this.audit = audit;
        this.events = events;
        this.zone = ZoneId.of(zone);
        this.defaultMarginRate = defaultMarginRate;
    }

    ZoneId zone() { return zone; }

    // ---- who is calling

    Caller caller(Jwt jwt, Authentication auth) {
        UUID tenant = TenantContext.require(), user = UUID.fromString(jwt.getSubject());
        UUID employee = company.findEmployeeByUser(tenant, user).map(EmployeeView::id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "No employee profile for this account"));
        Set<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority().replaceFirst("^ROLE_", "")).collect(Collectors.toSet());
        return new Caller(tenant, user, employee, roles);
    }

    record PlatformCaller(UUID tenant, UUID userId, Set<String> roles) {}

    /**
     * The platform operator (a super administrator). It does not need an employee profile: the person who runs the platform is not
     * an employee of the company whose campaigns they are looking at.
     */
    PlatformCaller platform(Jwt jwt, Authentication auth) {
        Set<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority().replaceFirst("^ROLE_", "")).collect(Collectors.toSet());
        if (!roles.contains("SUPER_ADMIN")) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Platform administrators only");
        return new PlatformCaller(TenantContext.require(), UUID.fromString(jwt.getSubject()), roles);
    }

    /** Whoever may quote, receive and hand out: the office boy, or an administrator acting for him. */
    Caller staff(Jwt jwt, Authentication auth) {
        Caller c = caller(jwt, auth);
        if (!c.admin() && !c.provider() && !c.coordinator()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Office staff only");
        return c;
    }

    /**
     * Runs the campaign: raises it, hands it to a supplier, cancels it. Approving a quotation commits the company's money and
     * stays with the administrator, so this is deliberately not the same gate as {@link #admin}.
     */
    Caller manage(Jwt jwt, Authentication auth) {
        Caller c = caller(jwt, auth);
        if (!c.admin() && !c.coordinator()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Company administrators or the service coordinator only");
        return c;
    }

    /** The vendors of one type that this person runs, looked up from vendor.vendor_managers rather than trusted from a request. */
    List<UUID> myVendorsOfType(Caller c, com.app.vendor.VendorType type) {
        return db.query("select v.id from vendor.vendor_managers m join vendor.vendors v on v.id=m.vendor_id "
                        + "where m.tenant_id=? and m.employee_id=? and v.type=? and v.active",
                (rs, n) -> rs.getObject(1, UUID.class), c.tenant(), c.employeeId(), type.name());
    }

    Caller admin(Jwt jwt, Authentication auth) {
        Caller c = caller(jwt, auth);
        if (!c.admin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Company administrators only");
        return c;
    }

    // ---- the platform's margin

    /**
     * The margin is the platform's, not the company's, so it comes from the platform's own setting. Only a super administrator (the
     * platform side) may override it for one campaign; a company administrator approving a quote does not set the platform's cut.
     */
    BigDecimal marginRate(Caller c, BigDecimal requested) {
        if (requested == null) return defaultMarginRate;
        if (!c.superAdmin()) throw new DomainException("MARGIN_RATE_NOT_ALLOWED: only the platform can set the margin");
        if (requested.signum() < 0 || requested.compareTo(new BigDecimal("0.5")) > 0) throw new DomainException("MARGIN_RATE_INVALID: use a rate between 0 and 0.5");
        return requested;
    }

    // ---- who receives it

    /** The people a campaign is for, fixed now: everyone active, one department, or an explicit list. */
    List<UUID> recipients(UUID tenant, String scope, UUID departmentId, Collection<UUID> employeeIds) {
        List<EmployeeView> people = company.listEmployees(tenant).stream().filter(EmployeeView::active).toList();
        List<UUID> chosen;
        switch (scope) {
            case "ALL" -> chosen = people.stream().map(EmployeeView::id).toList();
            case "DEPARTMENT" -> {
                if (departmentId == null) throw new DomainException("DEPARTMENT_REQUIRED: choose the department that receives the gift");
                boolean known = company.listDepartments(tenant).stream().anyMatch(d -> d.id().equals(departmentId));
                if (!known) throw new DomainException("DEPARTMENT_INVALID: that department is not part of this company");
                chosen = people.stream().filter(p -> departmentId.equals(p.departmentId())).map(EmployeeView::id).toList();
            }
            case "LIST" -> {
                if (employeeIds == null || employeeIds.isEmpty()) throw new DomainException("RECIPIENTS_REQUIRED: choose who receives the gift");
                Set<UUID> known = people.stream().map(EmployeeView::id).collect(Collectors.toSet());
                List<UUID> wanted = new ArrayList<>(new LinkedHashSet<>(employeeIds));
                for (UUID id : wanted) {
                    if (!known.contains(id)) throw new DomainException("RECIPIENT_INVALID: " + id + " is not an active employee of this company");
                }
                chosen = wanted;
            }
            default -> throw new DomainException("RECIPIENT_SCOPE_INVALID: use ALL, DEPARTMENT or LIST");
        }
        if (chosen.isEmpty()) throw new ConflictException("NO_RECIPIENTS: nobody matches this campaign, so there is nothing to buy");
        return chosen;
    }

    // ---- telling people

    void notify(UUID tenant, Collection<UUID> recipients, String titleEn, String titleAr, String bodyEn, String bodyAr, String targetType, UUID target) {
        if (recipients == null || recipients.isEmpty()) return;
        // A message with no body under it reads as a broken screen; the title and what it is about is the least it says.
        String en = bodyEn == null || bodyEn.isBlank() ? titleEn : bodyEn;
        String ar = bodyAr == null || bodyAr.isBlank() ? titleAr : bodyAr;
        events.publishEvent(new GiftNotification(tenant, recipients, Map.of("t_en", titleEn, "t_ar", titleAr, "b_en", en, "b_ar", ar), targetType, String.valueOf(target),
                com.app.shared.ActingUser.id()));
    }

    /** The people who raise and approve campaigns: the administrators of the company. */
    List<UUID> administrators(UUID tenant) {
        return company.employeesWithRole(tenant, Role.COMPANY_ADMIN).stream().map(EmployeeView::id).toList();
    }

    /** The people who get a quote, receive the goods and hand them out: the office boys. */
    List<UUID> officeBoys(UUID tenant) {
        return company.employeesWithRole(tenant, Role.OFFICE_PROVIDER).stream().map(EmployeeView::id).toList();
    }

    void audit(Caller c, String action, UUID campaignId, String detail) {
        audit.record(c.userId(), action, "GIFT_CAMPAIGN", String.valueOf(campaignId), detail == null ? "{}" : detail);
    }
}
