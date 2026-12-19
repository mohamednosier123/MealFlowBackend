package com.app.ai;

import com.app.ordering.OrderView;
import java.util.List;
import java.util.UUID;

public interface AssistantApi {
    /** One turn of the conversation (Arabic, Egyptian Arabic or English). May return a draft order, never a placed one. */
    AssistantReply chat(UUID tenantId, UUID employeeId, String message);

    List<AssistantMessageView> history(UUID tenantId, UUID employeeId);

    /** Deletes the person's conversation history. Saved usual orders are kept. */
    void clearHistory(UUID tenantId, UUID employeeId);

    /**
     * The person tells (by typing or speaking) what the vendor said on a call. The assistant works out whether the order was confirmed, refused,
     * delayed, changed, is on the way or delivered, and how many minutes it needs, and records that on the order for everyone on it.
     * Phone audio itself is never recorded or listened to.
     */
    CallAnalysisView analyzeCall(UUID tenantId, UUID employeeId, UUID callId, String note);

    /** The explicit confirmation: only this places the order. A draft can be confirmed once. */
    OrderView confirmDraft(UUID tenantId, UUID employeeId, UUID draftId);
}
