package com.app.ai.api;

import com.app.ai.AssistantApi;
import com.app.ai.AssistantMessageView;
import com.app.ai.AssistantReply;
import com.app.ai.DraftLine;
import com.app.ai.DraftView;
import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.ordering.OrderView;
import com.app.shared.NotFoundException;
import com.app.shared.TenantContext;
import com.app.shared.web.MoneyDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ai")
class AssistantController {

    record ChatRequest(@NotBlank @Size(max = 1000) String message) {}
    record LineResponse(UUID itemId, String name, int quantity, MoneyDto unitPrice) {}
    record DraftResponse(UUID id, UUID vendorId, String vendorName, List<LineResponse> lines, MoneyDto itemsTotal, MoneyDto deliveryFee,
                         MoneyDto companySubsidy, MoneyDto employeePays, List<com.app.pricing.SubsidyNote> notes) {}
    record ReplyResponse(String language, String text, List<String> quickReplies, DraftResponse draft) {}
    record MessageResponse(String role, String text, Instant createdAt) {}
    record CallNoteRequest(@NotBlank @Size(max = 1000) String note) {}
    record CallAnalysisResponse(String outcome, Integer etaMinutes) {}
    record ConfirmedResponse(UUID orderId, String vendorName, String status, MoneyDto employeePays) {}

    private final AssistantApi assistant;
    private final CompanyApi company;

    AssistantController(AssistantApi assistant, CompanyApi company) {
        this.assistant = assistant;
        this.company = company;
    }

    @PostMapping("/chat")
    ReplyResponse chat(@Valid @RequestBody ChatRequest r, @AuthenticationPrincipal Jwt jwt) {
        AssistantReply reply = assistant.chat(TenantContext.require(), employee(jwt).id(), r.message());
        return new ReplyResponse(reply.language(), reply.text(), reply.quickReplies(), reply.draft() == null ? null : draft(reply.draft()));
    }

    @GetMapping("/history")
    List<MessageResponse> history(@AuthenticationPrincipal Jwt jwt) {
        return assistant.history(TenantContext.require(), employee(jwt).id()).stream().map(AssistantController::message).toList();
    }

    /** Privacy: the person can delete the whole conversation. */
    @DeleteMapping("/history")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clear(@AuthenticationPrincipal Jwt jwt) {
        assistant.clearHistory(TenantContext.require(), employee(jwt).id());
    }

    /** The caller tells what the vendor said (typed or dictated); the assistant understands it and records it on the order. */
    @PostMapping("/calls/{id}/analyze")
    CallAnalysisResponse analyzeCall(@PathVariable UUID id, @Valid @RequestBody CallNoteRequest r, @AuthenticationPrincipal Jwt jwt) {
        var a = assistant.analyzeCall(TenantContext.require(), employee(jwt).id(), id, r.note());
        return new CallAnalysisResponse(a.outcome(), a.etaMinutes());
    }

    /** The explicit confirmation: pressing the button on the draft card is what places the order. */
    @PostMapping("/drafts/{id}/confirm")
    ConfirmedResponse confirm(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        OrderView o = assistant.confirmDraft(TenantContext.require(), employee(jwt).id(), id);
        return new ConfirmedResponse(o.id(), o.vendorName(), o.status().name(), MoneyDto.of(o.employeePays()));
    }

    private EmployeeView employee(Jwt jwt) {
        return company.findEmployeeByUser(TenantContext.require(), UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new NotFoundException("Employee profile not found"));
    }

    private static DraftResponse draft(DraftView d) {
        return new DraftResponse(d.id(), d.vendorId(), d.vendorName(), d.lines().stream().map(AssistantController::line).toList(), MoneyDto.of(d.itemsTotal()),
                MoneyDto.of(d.deliveryFee()), MoneyDto.of(d.companySubsidy()), MoneyDto.of(d.employeePays()), d.notes());
    }

    private static LineResponse line(DraftLine l) { return new LineResponse(l.itemId(), l.name(), l.quantity(), MoneyDto.of(l.unitPrice())); }

    private static MessageResponse message(AssistantMessageView m) { return new MessageResponse(m.role(), m.text(), m.createdAt()); }
}
