package com.app.company.api;

import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.DepartmentView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.shared.NotFoundException;
import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The tenant always comes from the verified JWT (TenantContext), never from the request. */
@RestController
@RequestMapping("/api/v1")
class CompanyController {

    record RegisterCompanyRequest(@NotBlank String companyName, @NotBlank String adminFullName,
                                  @NotBlank @Email String adminEmail, @NotBlank @Size(min = 10) String adminPassword) {}

    record AddEmployeeRequest(@NotBlank String fullName, @NotBlank @Email String email,
                              @NotBlank @Size(min = 10) String initialPassword, UUID departmentId,
                              java.util.Set<com.app.identity.Role> roles) {}

    record DirectoryEntry(UUID id, String fullName) {}

    record CreateDepartmentRequest(@NotBlank String name) {}

    private final CompanyApi company;

    CompanyController(CompanyApi company) { this.company = company; }

    @PostMapping("/companies")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    CompanyView registerCompany(@Valid @RequestBody RegisterCompanyRequest r) {
        return company.registerCompany(new RegisterCompanyCommand(
                r.companyName(), r.adminFullName(), r.adminEmail(), r.adminPassword()));
    }

    @GetMapping("/employees/me")
    EmployeeView me(@AuthenticationPrincipal Jwt jwt) {
        return company.findEmployeeByUser(TenantContext.require(), UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new NotFoundException("Employee profile not found"));
    }

    /** Names only, for inviting colleagues to a shared order. Everyone in the company can read it. */
    @GetMapping("/employees/directory")
    List<DirectoryEntry> directory() {
        return company.listEmployees(TenantContext.require()).stream().filter(EmployeeView::active)
                .map(e -> new DirectoryEntry(e.id(), e.fullName())).sorted(java.util.Comparator.comparing(DirectoryEntry::fullName)).toList();
    }

    /** The company's drivers, with their names and work emails: whoever hands work out, not whoever orders food. */
    @GetMapping("/employees/drivers")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','OFFICE_PROVIDER')")
    List<EmployeeView> drivers() {
        return company.employeesWithRole(TenantContext.require(), com.app.identity.Role.DRIVER);
    }

    @GetMapping("/employees")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    List<EmployeeView> employees() {
        return company.listEmployees(TenantContext.require());
    }

    @PostMapping("/employees")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    EmployeeView addEmployee(@Valid @RequestBody AddEmployeeRequest r) {
        return company.addEmployee(TenantContext.require(),
                new AddEmployeeCommand(r.fullName(), r.email(), r.initialPassword(), r.departmentId(), r.roles()));
    }

    record EmployeeUpdate(Boolean active) {}

    /**
     * Turning an employee off, or back on. Deactivation is not deletion: the orders, the ledger and the reports keep
     * pointing at the same person, so nothing has to be rewritten when someone leaves.
     */
    @org.springframework.web.bind.annotation.PatchMapping("/employees/{employeeId}")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    EmployeeView updateEmployee(@org.springframework.web.bind.annotation.PathVariable UUID employeeId,
                                @RequestBody EmployeeUpdate r,
                                @AuthenticationPrincipal Jwt jwt) {
        if (r.active() == null) throw new com.app.shared.DomainException("active is required");
        var me = company.findEmployeeByUser(TenantContext.require(), UUID.fromString(jwt.getSubject())).orElse(null);
        if (!r.active() && me != null && me.id().equals(employeeId))
            throw new com.app.shared.ConflictException("CANNOT_DEACTIVATE_YOURSELF: ask another administrator");
        return company.setActive(TenantContext.require(), employeeId, r.active());
    }

    /** A driver does not read the company's departments: nothing in his day is organised by them. */
    @GetMapping("/departments")
    @PreAuthorize("!hasRole('DRIVER')")
    List<DepartmentView> departments() {
        return company.listDepartments(TenantContext.require());
    }

    @PostMapping("/departments")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    DepartmentView createDepartment(@Valid @RequestBody CreateDepartmentRequest r) {
        return company.createDepartment(TenantContext.require(), r.name());
    }
}
