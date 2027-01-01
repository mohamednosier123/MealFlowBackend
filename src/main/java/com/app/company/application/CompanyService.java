package com.app.company.application;

import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.DepartmentView;
import com.app.company.EmployeeRegistered;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.company.domain.Company;
import com.app.company.domain.CompanyRepository;
import com.app.company.domain.Department;
import com.app.company.domain.DepartmentRepository;
import com.app.company.domain.Employee;
import com.app.company.domain.EmployeeRepository;
import com.app.identity.IdentityApi;
import com.app.identity.RegisterUserCommand;
import com.app.identity.Role;
import com.app.identity.UserView;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * One @Transactional boundary per use case: company, admin login and employee row commit or roll back together.
 * Identity is called synchronously (in-process) because the order of events matters for consistency.
 */
@Service
@Transactional
class CompanyService implements CompanyApi {

    private final CompanyRepository companies;
    private final DepartmentRepository departments;
    private final EmployeeRepository employees;
    private final IdentityApi identity;
    private final ApplicationEventPublisher events;

    CompanyService(CompanyRepository companies, DepartmentRepository departments, EmployeeRepository employees,
                   IdentityApi identity, ApplicationEventPublisher events) {
        this.companies = companies;
        this.departments = departments;
        this.employees = employees;
        this.identity = identity;
        this.events = events;
    }

    @Override
    public CompanyView registerCompany(RegisterCompanyCommand c) {
        Company company = companies.save(new Company(UUID.randomUUID(), c.companyName(), true));
        UserView admin = identity.registerUser(new RegisterUserCommand(
                company.id(), c.adminEmail(), c.adminPassword(), Set.of(Role.COMPANY_ADMIN)));
        Employee employee = employees.save(new Employee(
                UUID.randomUUID(), company.id(), admin.id(), null, c.adminFullName(), admin.email(), true));
        events.publishEvent(new EmployeeRegistered(company.id(), employee.id(), admin.id()));
        return new CompanyView(company.id(), company.name());
    }

    @Override
    public DepartmentView createDepartment(UUID tenantId, String name) {
        if (departments.existsByTenantAndName(tenantId, name)) throw new ConflictException("Department already exists");
        Department d = departments.save(new Department(UUID.randomUUID(), tenantId, name));
        return new DepartmentView(d.id(), d.name());
    }

    @Override
    @Transactional(readOnly = true)
    public List<DepartmentView> listDepartments(UUID tenantId) {
        return departments.findAllByTenant(tenantId).stream().map(d -> new DepartmentView(d.id(), d.name())).toList();
    }

    @Override
    public EmployeeView addEmployee(UUID tenantId, AddEmployeeCommand c) {
        if (c.departmentId() != null) {
            departments.findByTenantAndId(tenantId, c.departmentId())
                    .orElseThrow(() -> new NotFoundException("Department not found"));
        }
        Set<Role> roles = c.staffOnly() ? new HashSet<>() : new HashSet<>(Set.of(Role.EMPLOYEE));
        if (c.roles() != null) {
            if (c.roles().contains(Role.SUPER_ADMIN)) throw new DomainException("SUPER_ADMIN cannot be assigned to an employee");
            roles.addAll(c.roles());
        }
        UserView user = identity.registerUser(new RegisterUserCommand(tenantId, c.email(), c.initialPassword(), roles));
        Employee e = employees.save(new Employee(
                UUID.randomUUID(), tenantId, user.id(), c.departmentId(), c.fullName(), user.email(), true));
        events.publishEvent(new EmployeeRegistered(tenantId, e.id(), user.id()));
        return toView(e);
    }

    @Override
    @Transactional
    public EmployeeView setActive(UUID tenantId, UUID employeeId, boolean active) {
        Employee e = employees.findByTenantAndId(tenantId, employeeId).orElseThrow(() -> new NotFoundException("Employee not found"));
        Employee saved = employees.save(new Employee(e.id(), e.tenantId(), e.userId(), e.departmentId(), e.fullName(), e.email(), active));
        identity.setActive(e.userId(), active);
        return toView(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeView> listEmployees(UUID tenantId) {
        return employees.findAllByTenant(tenantId).stream().map(this::toView).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EmployeeView> findEmployee(UUID tenantId, UUID employeeId) {
        return employees.findByTenantAndId(tenantId, employeeId).map(this::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EmployeeView> findEmployeeByUser(UUID tenantId, UUID userId) {
        return employees.findByTenantAndUser(tenantId, userId).map(this::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeView> employeesWithRole(UUID tenantId, Role role) {
        return identity.usersWithRole(tenantId, role).stream()
                .map(u -> employees.findByTenantAndUser(tenantId, u.id())).flatMap(Optional::stream).map(this::toView).toList();
    }

    private EmployeeView toView(Employee e) {
        java.util.Set<Role> roles = identity.findUser(e.userId()).map(com.app.identity.UserView::roles).orElseGet(java.util.Set::of);
        List<String> names = roles.stream().map(Enum::name).sorted().toList();
        boolean serviceRole = roles.stream().anyMatch(r -> r != Role.EMPLOYEE);
        return new EmployeeView(e.id(), e.userId(), e.departmentId(), e.fullName(), e.email(), e.active(), names, serviceRole);
    }
}
