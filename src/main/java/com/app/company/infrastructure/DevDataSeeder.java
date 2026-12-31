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

    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final IdentityApi identity;
    private final CompanyApi company;
    private final ApplicationEventPublisher events;

    DevDataSeeder(IdentityApi identity, CompanyApi company, ApplicationEventPublisher events, org.springframework.jdbc.core.JdbcTemplate db) {
        this.db = db;
        this.identity = identity;
        this.company = company;
        this.events = events;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identity.findByEmail("root@mealflow.local").isEmpty()) {
            identity.registerUser(new RegisterUserCommand(new UUID(0, 0), "root@mealflow.local", PASSWORD, Set.of(Role.SUPER_ADMIN)));
        }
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
