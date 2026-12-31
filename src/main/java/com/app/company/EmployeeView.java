package com.app.company;

import java.util.List;
import java.util.UUID;

/**
 * One person in the company.
 *
 * @param roles       every role the person holds, as names the client reads (EMPLOYEE, DRIVER, BUFFET_OPERATOR, ...)
 * @param serviceRole true when the person holds a role other than EMPLOYEE: a driver, an office boy, a buffet
 *                    operator, a vendor, a coordinator, finance or an administrator. Those people work in the app
 *                    without ordering food and without an allowance, so a staff list has to tell them apart.
 */
public record EmployeeView(UUID id, UUID userId, UUID departmentId, String fullName, String email, boolean active,
                           List<String> roles, boolean serviceRole) {}
