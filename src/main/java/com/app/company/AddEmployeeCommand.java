package com.app.company;

import com.app.identity.Role;
import java.util.Set;
import java.util.UUID;

/** {@code roles} are extra roles on top of EMPLOYEE (for example VENDOR_MANAGER). SUPER_ADMIN can never be assigned here. */
public record AddEmployeeCommand(String fullName, String email, String initialPassword, UUID departmentId, Set<Role> roles) {
    public AddEmployeeCommand(String fullName, String email, String initialPassword, UUID departmentId) {
        this(fullName, email, initialPassword, departmentId, null);
    }
}
