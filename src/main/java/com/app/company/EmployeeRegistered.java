package com.app.company;

import java.util.UUID;

/** Published after an employee (and their login) was created. Future listeners: Notifications, Reporting. */
public record EmployeeRegistered(UUID tenantId, UUID employeeId, UUID userId) {}
