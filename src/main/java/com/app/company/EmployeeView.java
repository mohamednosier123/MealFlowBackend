package com.app.company;

import java.util.UUID;

public record EmployeeView(UUID id, UUID userId, UUID departmentId, String fullName, String email, boolean active) {}
