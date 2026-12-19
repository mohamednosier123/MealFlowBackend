package com.app.ordering.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderCallRepository {
    OrderCall save(OrderCall call);
    Optional<OrderCall> findById(UUID tenantId, UUID id);
    List<OrderCall> findByTarget(UUID tenantId, String targetKind, UUID targetId);
}
