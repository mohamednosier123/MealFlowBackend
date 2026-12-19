package com.app.ai.domain;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface AssistantRepository {
    void saveMessage(UUID tenantId, UUID employeeId, String role, String text);
    List<StoredMessage> history(UUID tenantId, UUID employeeId, int limit);
    void clearHistory(UUID tenantId, UUID employeeId);

    Draft saveDraft(Draft draft);
    /** The order card the person most likely still has on screen. */
    Optional<Draft> latestPendingDraft(UUID tenantId, UUID employeeId, java.time.Instant since);
    Optional<Draft> findDraft(UUID tenantId, UUID employeeId, UUID draftId);
    void markDraft(UUID draftId, String status);

    /** Replaces the saved usual order of this person at this vendor. */
    void saveUsual(UUID tenantId, UUID employeeId, UUID vendorId, List<RuleBrain.DraftItem> items);
    Map<UUID, List<RuleBrain.DraftItem>> savedUsuals(UUID tenantId, UUID employeeId);
}
