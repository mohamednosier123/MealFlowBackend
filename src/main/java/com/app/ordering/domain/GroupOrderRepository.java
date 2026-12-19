package com.app.ordering.domain;

import com.app.ordering.GroupOrderStatus;
import java.util.List;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface GroupOrderRepository {
    GroupOrder save(GroupOrder order);
    Optional<GroupOrder> findById(UUID tenantId, UUID id);

    /** Locks the row until the transaction ends, so two people editing at once are applied one after the other. */
    Optional<GroupOrder> findByIdForUpdate(UUID tenantId, UUID id);

    Optional<GroupOrder> findByShareCode(UUID tenantId, String shareCode);
    boolean shareCodeExists(UUID tenantId, String shareCode);
    List<GroupOrder> findByMember(UUID tenantId, UUID employeeId, int page, int size);
    List<GroupOrder> findAll(UUID tenantId, GroupOrderStatus status, int page, int size);
    List<GroupOrder> findExpiredOpen(Instant now,int limit);
}
