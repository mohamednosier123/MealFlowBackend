package com.app.ordering.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface GroupMessageRepository {
    GroupMessage save(GroupMessage message);

    /** Oldest first; {@code after} lets the app ask only for what is new. */
    List<GroupMessage> find(UUID tenantId, UUID groupOrderId, Instant after, int limit);
}
