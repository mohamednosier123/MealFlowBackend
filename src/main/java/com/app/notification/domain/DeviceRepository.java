package com.app.notification.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface DeviceRepository {
    /** One row per token: registering a token again moves it to the new owner and language (a shared phone, a re-login). */
    void upsert(UUID tenantId, UUID employeeId, String token, String platform, String language);
    List<Device> findByEmployees(UUID tenantId, Collection<UUID> employeeIds);
    void deleteByToken(String token);
}
