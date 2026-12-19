package com.app.ordering;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderCallApi {
    /** targetKind is ORDER (an individual order) or GROUP (a shared order). Only the owner / a participant can call. */
    CallView start(UUID tenantId, UUID employeeId, String targetKind, UUID targetId, CallChannel channel);

    /** The vendor's manager picks up an app call. */
    CallView answer(UUID tenantId, UUID staffEmployeeId, UUID callId);

    CallView end(UUID tenantId, UUID employeeId, UUID callId);

    /** What the caller says the vendor told them, with what the assistant understood from it. */
    CallView recordOutcome(UUID tenantId, UUID employeeId, UUID callId, String note, String outcome, Integer etaMinutes);

    Optional<CallView> find(UUID tenantId, UUID callId);

    List<CallView> forTarget(UUID tenantId, String targetKind, UUID targetId);

    /** The latest delivery time the vendor gave on a call, if any. */
    Optional<Integer> latestEta(UUID tenantId, String targetKind, UUID targetId);
}
