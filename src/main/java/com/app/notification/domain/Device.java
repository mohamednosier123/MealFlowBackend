package com.app.notification.domain;

import java.util.UUID;

public record Device(UUID employeeId, String token, String platform, String language) {}
