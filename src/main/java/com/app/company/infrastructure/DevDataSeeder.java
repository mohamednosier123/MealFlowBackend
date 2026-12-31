package com.app.company.infrastructure;

import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.DemoTenantSeeded;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.IdentityApi;
import com.app.identity.RegisterUserCommand;
import com.app.identity.Role;
import com.app.identity.UserView;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Local development only (profile "dev"). Safe to run on every start: it creates only what is missing, so a database
 * seeded by an older version gets the newer demo accounts, menus and policies without being reset.
 */
@Component
@Profile("dev")
class DevDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);
    private static final String PASSWORD = "ChangeMe-123!";
    private static final String ADMIN_EMAIL = "admin@demo.local";
    private static final String PLATFORM_ADMIN_EMAIL = "root@mealflow.local";

    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final IdentityApi identity;
    private final CompanyApi company;
    private final ApplicationEventPublisher events;
    private final boolean platformAdminWanted;

    DevDataSeeder(IdentityApi identity, CompanyApi company, ApplicationEventPublisher events, org.springframework.jdbc.core.JdbcTemplate db,
                  @org.springframework.beans.factory.annotation.Value("${app.demo.platform-admin:false}") boolean platformAdminWanted) {
        this.db = db;
        this.identity = identity;
        this.company = company;
        this.events = events;
        this.platformAdminWanted = platformAdminWanted;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedPlatformAdmin();
        UserView admin = identity.findByEmail(ADMIN_EMAIL).orElse(null);
        UUID tenant = admin != null
                ? admin.tenantId()
                : company.registerCompany(new RegisterCompanyCommand("Demo Co", "Demo Admin", ADMIN_EMAIL, PASSWORD)).id();

        ensureEmployee(tenant, "Demo Employee", "employee@demo.local", Set.of());
        ensureEmployee(tenant, "Demo Vendor Manager", "vendor@demo.local", Set.of(Role.VENDOR_MANAGER), true);
        // one account for every role, so each part of the app can be tried with the right person (all use the demo password)
        ensureEmployee(tenant, "Demo Employee 2", "employee2@demo.local", Set.of());
        ensureEmployee(tenant, "Demo Driver", "driver@demo.local", Set.of(Role.DRIVER));
        ensureEmployee(tenant, "Demo Buffet Operator", "buffet@demo.local", Set.of(Role.BUFFET_OPERATOR), true);
        ensureEmployee(tenant, "Demo Finance", "finance@demo.local", Set.of(Role.FINANCE_ADMIN), true);
        ensureEmployee(tenant, "Demo Office Boy", "office@demo.local", Set.of(Role.OFFICE_PROVIDER));
        // the service coordinator: raises maintenance requests and assigns the vendor, with no reports and no budget
        ensureEmployee(tenant, "Demo Service Coordinator", "coordinator@demo.local", Set.of(Role.SERVICE_COORDINATOR), true);

        seedDepartments(tenant);
        db.update("insert into office.service_coordinators(tenant_id, employee_id, service) "
                + "select ?, e.id, s.service from company.employees e cross join (values ('MAINTENANCE'),('GIFTS'),('CLEANING'),('PANTRY')) as s(service) "
                + "where e.tenant_id=? and e.email='coordinator@demo.local' on conflict do nothing", tenant, tenant);

        // The repair workshop maintenance requests are assigned to, run by the same demo vendor manager.
        UUID workshop = db.query("select id from vendor.vendors where tenant_id=? and type='MAINTENANCE'",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, tenant);
        if (workshop == null) {
            workshop = UUID.randomUUID();
            db.update("insert into vendor.vendors(id,tenant_id,name,name_ar,name_en,type,active,delivery_fee,created_at) "
                    + "values (?,?,?,?,?,?,true,0,now())",
                    workshop, tenant, "Maintenance Workshop", "ورشة الصيانة", "Maintenance Workshop", "MAINTENANCE");
        }
        db.update("insert into vendor.vendor_managers(tenant_id,employee_id,vendor_id) "
                + "select ?, e.id, ? from company.employees e where e.tenant_id=? and e.email='vendor@demo.local' "
                + "on conflict do nothing", tenant, workshop, tenant);

        // Other modules add their own demo data when it is missing (each listener checks first).
        events.publishEvent(new DemoTenantSeeded(tenant));
        log.info("Dev data ready: root@mealflow.local, admin@demo.local, vendor@demo.local, employee@demo.local (password {})", PASSWORD);
    }

    /**
     * The platform administrator (a super administrator, outside every company). Its address and password are published
     * in this repository, so it is only created when app.demo.platform-admin=true, and one that still carries the
     * published password is switched off as soon as the database holds real (non-demo) accounts. The demo server is
     * reachable from the internet: on it, this account could read across companies.
     */
    private void seedPlatformAdmin() {
        var existing = identity.findByEmail(PLATFORM_ADMIN_EMAIL);
        if (existing.isEmpty()) {
            if (!platformAdminWanted) {
                log.info("Platform administrator {} not created: app.demo.platform-admin is false", PLATFORM_ADMIN_EMAIL);
                return;
            }
            identity.registerUser(new RegisterUserCommand(new UUID(0, 0), PLATFORM_ADMIN_EMAIL, PASSWORD, Set.of(Role.SUPER_ADMIN)));
            return;
        }
        if (!hasPublishedPassword(PLATFORM_ADMIN_EMAIL)) return;
        if (!hasRealAccounts()) {
            log.warn("Platform administrator {} still uses the demo password published in this repository. It is switched off "
                    + "as soon as a real company is on this database; set app.demo.platform-admin=false and give it a real password.",
                    PLATFORM_ADMIN_EMAIL);
            return;
        }
        db.update("update identity.users set active=false where email=?", PLATFORM_ADMIN_EMAIL);
        log.warn("Platform administrator {} used the demo password published in this repository and has been switched off "
                + "because this database holds real accounts. Set a real password before using it again.", PLATFORM_ADMIN_EMAIL);
    }

    private boolean hasPublishedPassword(String email) {
        String hash = db.query("select password_hash from identity.users where email=?", (rs, n) -> rs.getString(1), email)
                .stream().findFirst().orElse(null);
        return hash != null && new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().matches(PASSWORD, hash);
    }

    /** True when somebody other than a seeded demo account has signed up: the demo accounts all live on the demo domains. */
    private boolean hasRealAccounts() {
        Integer n = db.queryForObject("select count(*) from identity.users where email <> ? "
                + "and email not like '%@demo.local' and email not like '%@demo150.mealflow.local'", Integer.class, PLATFORM_ADMIN_EMAIL);
        return n != null && n > 0;
    }

    /**
     * Two departments on the demo company, so the consumption report has something to group by and the department
     * filter is not empty. Only when the company has none: an administrator's own departments are never touched.
     */
    private void seedDepartments(UUID tenant) {
        Integer existing = db.queryForObject("select count(*) from company.departments where tenant_id=?", Integer.class, tenant);
        if (existing != null && existing > 0) return;
        UUID operations = UUID.randomUUID(), finance = UUID.randomUUID();
        db.update("insert into company.departments(id,tenant_id,name) values(?,?,?)", operations, tenant, "Operations");
        db.update("insert into company.departments(id,tenant_id,name) values(?,?,?)", finance, tenant, "Finance");
        db.update("update company.employees set department_id=? where tenant_id=? and email in ('employee@demo.local','employee2@demo.local','driver@demo.local','office@demo.local','buffet@demo.local')", operations, tenant);
        db.update("update company.employees set department_id=? where tenant_id=? and email in ('admin@demo.local','finance@demo.local','vendor@demo.local')", finance, tenant);
    }

    private void ensureEmployee(UUID tenant, String name, String email, Set<Role> roles) {
        ensureEmployee(tenant, name, email, roles, false);
    }

    /** A staff account is created with its own role only: no employee role means no ordering allowance on its home. */
    private void ensureEmployee(UUID tenant, String name, String email, Set<Role> roles, boolean staffOnly) {
        if (identity.findByEmail(email).isEmpty()) {
            company.addEmployee(tenant, new AddEmployeeCommand(name, email, PASSWORD, null, roles, staffOnly));
        }
    }
}
