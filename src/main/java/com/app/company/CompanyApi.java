package com.app.company;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Public contract of the Company module. Every method that reads tenant data takes the tenant id explicitly. */
public interface CompanyApi {
    CompanyView registerCompany(RegisterCompanyCommand command);
    DepartmentView createDepartment(UUID tenantId, String name);
    List<DepartmentView> listDepartments(UUID tenantId);
    EmployeeView addEmployee(UUID tenantId, AddEmployeeCommand command);
    List<EmployeeView> listEmployees(UUID tenantId);
    Optional<EmployeeView> findEmployee(UUID tenantId, UUID employeeId);
    Optional<EmployeeView> findEmployeeByUser(UUID tenantId, UUID userId);

    /** For example the vendor managers of the company, who must be told when an order arrives. */
    List<EmployeeView> employeesWithRole(UUID tenantId, com.app.identity.Role role);

    /** Deactivating keeps every record the person made; it only stops them working in the company. */
    EmployeeView setActive(UUID tenantId, UUID employeeId, boolean active);
}
