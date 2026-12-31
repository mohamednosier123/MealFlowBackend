package com.app.company;

import com.app.identity.Role;
import java.util.Set;
import java.util.UUID;

/**
 * {@code roles} are extra roles on top of EMPLOYEE (for example VENDOR_MANAGER). SUPER_ADMIN can never be assigned here.
 * {@code staffOnly} creates the person without the EMPLOYEE role: a kitchen, a finance desk or a coordinator is on the
 * payroll but does not order food, so their app must not open on an employee allowance they will never use.
 */
public record AddEmployeeCommand(String fullName, String email, String initialPassword, UUID departmentId, Set<Role> roles,
                                 boolean staffOnly) {
    public AddEmployeeCommand(String fullName, String email, String initialPassword, UUID departmentId, Set<Role> roles) {
        this(fullName, email, initialPassword, departmentId, roles, false);
    }

    public AddEmployeeCommand(String fullName, String email, String initialPassword, UUID departmentId) {
        this(fullName, email, initialPassword, departmentId, null, false);
    }

    /** A staff account that carries its own role and no employee role. */
    public static AddEmployeeCommand staff(String fullName, String email, String initialPassword, Role role) {
        return new AddEmployeeCommand(fullName, email, initialPassword, null, Set.of(role), true);
    }
}
