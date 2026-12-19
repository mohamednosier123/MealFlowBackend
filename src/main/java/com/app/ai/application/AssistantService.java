package com.app.ai.application;

import com.app.ai.AssistantApi;
import com.app.ai.AssistantMessageView;
import com.app.ai.AssistantReply;
import com.app.ai.DraftLine;
import com.app.ai.DraftView;
import com.app.ai.CallAnalysisView;
import com.app.ai.domain.AssistantRepository;
import com.app.ai.domain.CallAnalysis;
import com.app.ai.domain.Catalog;
import com.app.ai.domain.Draft;
import com.app.ai.domain.RuleBrain;
import com.app.ai.domain.RuleBrain.DraftItem;
import com.app.ai.domain.RuleBrain.Source;
import com.app.ai.domain.RuleBrain.Usual;
import com.app.ai.domain.RuleBrain.UsualLine;
import com.app.ai.domain.StoredMessage;
import com.app.ordering.GroupOrderApi;
import com.app.ordering.GroupOrderSummary;
import com.app.ordering.OrderCallApi;
import com.app.ordering.OrderLineInput;
import com.app.ordering.OrderLineView;
import com.app.ordering.OrderQuoteView;
import com.app.ordering.OrderStatus;
import com.app.ordering.OrderView;
import com.app.ordering.OrderingApi;
import com.app.ordering.PlaceOrderCommand;
import com.app.shared.ConflictException;
import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.shared.NotFoundException;
import com.app.vendor.MenuItemView;
import com.app.vendor.MenuView;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Glue between the conversation and the rest of the system. The assistant only ever reads the real catalog and the person's own orders,
 * prepares drafts priced by the ordering module (subsidy included), and places an order only in confirmDraft: an explicit action by the person.
 */
@Service
@Transactional
class AssistantService implements AssistantApi {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    private final AssistantRepository repo;
    private final VendorApi vendors;
    private final OrderingApi ordering;
    private final GroupOrderApi groupOrders;
    private final OrderCallApi calls;
    private final ObjectProvider<LlmBrain> llm;

    AssistantService(AssistantRepository repo, VendorApi vendors, OrderingApi ordering, GroupOrderApi groupOrders, OrderCallApi calls, ObjectProvider<LlmBrain> llm) {
        this.repo = repo;
        this.vendors = vendors;
        this.ordering = ordering;
        this.groupOrders = groupOrders;
        this.calls = calls;
        this.llm = llm;
    }

    @Override
    public AssistantReply chat(UUID tenantId, UUID employeeId, String message) {
        String text = message == null ? "" : message.trim();
        if (text.isEmpty()) throw new DomainException("Say something first");
        if (text.length() > 1000) text = text.substring(0, 1000);

        List<StoredMessage> history = repo.history(tenantId, employeeId, 20);
        repo.saveMessage(tenantId, employeeId, "USER", text);
        Catalog catalog = catalog(tenantId);
        Map<UUID, List<DraftItem>> saved = repo.savedUsuals(tenantId, employeeId);
        RuleBrain.Memory memory = memory(tenantId, employeeId, saved, catalog);

        RuleBrain.DraftContext onScreen = repo.latestPendingDraft(tenantId, employeeId, Instant.now().minusSeconds(3600))
                .map(d -> new RuleBrain.DraftContext(d.vendorId(), d.items())).orElse(null);
        RuleBrain.Result result = think(text, history, catalog, memory, onScreen);

        if (result.save() != null) repo.saveUsual(tenantId, employeeId, result.save().vendorId(), result.save().items());
        DraftView draft = result.draft() == null ? null : prepareDraft(tenantId, employeeId, result.draft(), catalog);
        String reply = draft == null && result.draft() != null ? result.text() + "\n" + (result.language().equals("ar") ? "(مقدرتش أحسب السعر دلوقتي، جرب تاني.)" : "(I could not price it right now, try again.)") : result.text();
        repo.saveMessage(tenantId, employeeId, "ASSISTANT", reply);
        return new AssistantReply(result.language(), reply, result.quickReplies(), draft);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AssistantMessageView> history(UUID tenantId, UUID employeeId) {
        return repo.history(tenantId, employeeId, 60).stream().map(m -> new AssistantMessageView(m.role(), m.text(), m.createdAt())).toList();
    }

    @Override
    public void clearHistory(UUID tenantId, UUID employeeId) { repo.clearHistory(tenantId, employeeId); }

    @Override
    public CallAnalysisView analyzeCall(UUID tenantId, UUID employeeId, UUID callId, String note) {
        CallAnalysis.Result analysis = CallAnalysis.analyze(note);
        calls.recordOutcome(tenantId, employeeId, callId, note, analysis.outcome().name(), analysis.etaMinutes());
        return new CallAnalysisView(analysis.outcome().name(), analysis.etaMinutes());
    }

    @Override
    public OrderView confirmDraft(UUID tenantId, UUID employeeId, UUID draftId) {
        Draft draft = repo.findDraft(tenantId, employeeId, draftId).orElseThrow(() -> new NotFoundException("Draft not found"));
        if (!"PENDING".equals(draft.status())) throw new ConflictException("DRAFT_ALREADY_USED: this order was already placed");
        OrderView order = ordering.placeOrder(tenantId, employeeId, command(draft.vendorId(), draft.items()), "ai-draft-" + draftId);
        repo.markDraft(draftId, "CONFIRMED");
        return order;
    }

    // ------------------------------------------------------------------ internals

    private RuleBrain.Result think(String text, List<StoredMessage> history, Catalog catalog, RuleBrain.Memory memory, RuleBrain.DraftContext onScreen) {
        LlmBrain brain = llm.getIfAvailable();
        if (brain != null) {
            try {
                return brain.respond(text, history, catalog, memory, onScreen);
            } catch (RuntimeException e) {
                log.warn("Language model unavailable, using the built-in assistant: {}", e.getMessage());
            }
        }
        return RuleBrain.respond(text, catalog, memory, onScreen);
    }

    private DraftView prepareDraft(UUID tenantId, UUID employeeId, RuleBrain.DraftRequest request, Catalog catalog) {
        try {
            OrderQuoteView quote = ordering.quote(tenantId, employeeId, command(request.vendorId(), request.items()));
            Draft stored = repo.saveDraft(new Draft(UUID.randomUUID(), tenantId, employeeId, request.vendorId(), "PENDING", request.items(), Instant.now()));
            List<DraftLine> lines = new ArrayList<>();
            for (OrderLineView l : quote.lines()) lines.add(new DraftLine(l.itemId(), l.name(), l.quantity(), l.unitPrice()));
            return new DraftView(stored.id(), quote.vendorId(), quote.vendorName(), lines, quote.itemsTotal(), quote.deliveryFee(),
                    quote.companySubsidy(), quote.employeePays(), quote.notes());
        } catch (RuntimeException e) {
            log.info("Could not price an assistant draft: {}", e.getMessage());
            return null;
        }
    }

    private static PlaceOrderCommand command(UUID vendorId, List<DraftItem> items) {
        return new PlaceOrderCommand(vendorId, items.stream().map(i -> new OrderLineInput(i.itemId(), i.quantity())).toList(), null);
    }

    /** The real vendors and menus of the company. Inactive vendors are left out. */
    private Catalog catalog(UUID tenantId) {
        List<Catalog.Vendor> list = new ArrayList<>();
        for (VendorView v : vendors.listVendors(tenantId)) {
            if (!v.active()) continue;
            MenuView menu = vendors.getMenu(tenantId, v.id());
            List<Catalog.Item> items = new ArrayList<>();
            for (var category : menu.categories()) {
                for (MenuItemView i : category.items()) items.add(new Catalog.Item(v.id(), i.id(), i.name(), i.price(), i.available()));
            }
            list.add(new Catalog.Vendor(v.id(), v.name(), v.deliveryFee(), items));
        }
        return new Catalog(list);
    }

    /** A usual order the person taught the assistant wins; otherwise their most recent order from that vendor. */
    private RuleBrain.Memory memory(UUID tenantId, UUID employeeId, Map<UUID, List<DraftItem>> saved, Catalog catalog) {
        Map<UUID, Usual> usuals = new HashMap<>();
        for (OrderView o : ordering.myOrders(tenantId, employeeId, 0, 50)) {       // newest first
            if (o.status() == OrderStatus.CANCELLED || o.status() == OrderStatus.REJECTED || usuals.containsKey(o.vendorId())) continue;
            usuals.put(o.vendorId(), new Usual(o.vendorId(), o.lines().stream().map(l -> new UsualLine(l.itemId(), l.quantity())).toList(), Source.LAST_ORDER));
        }
        saved.forEach((vendorId, items) -> usuals.put(vendorId, new Usual(vendorId, items.stream().map(i -> new UsualLine(i.itemId(), i.quantity())).toList(), Source.SAVED)));
        usuals.keySet().removeIf(vendorId -> catalog.vendor(vendorId).isEmpty());
        return new RuleBrain.Memory() {
            @Override public Optional<Usual> usual(UUID vendorId) { return Optional.ofNullable(usuals.get(vendorId)); }
            @Override public List<Usual> usuals() { return List.copyOf(usuals.values()); }

            /** Latest orders (single and shared), newest first, each with the delivery time the vendor gave on a call. */
            @Override public List<RuleBrain.OrderBrief> recentOrders() {
                record Dated(Instant at, RuleBrain.OrderBrief brief) {}
                List<Dated> all = new ArrayList<>();
                for (OrderView o : ordering.myOrders(tenantId, employeeId, 0, 5)) {
                    if (o.status() != OrderStatus.SHARED) {
                        all.add(new Dated(o.createdAt(), new RuleBrain.OrderBrief(o.vendorName(), o.status().name(), calls.latestEta(tenantId, "ORDER", o.id()).orElse(null))));
                    }
                }
                for (GroupOrderSummary g : groupOrders.mine(tenantId, employeeId, 0, 5)) {
                    all.add(new Dated(g.createdAt(), new RuleBrain.OrderBrief(g.vendorName(), g.status().name(), calls.latestEta(tenantId, "GROUP", g.id()).orElse(null))));
                }
                return all.stream().sorted((a, c) -> c.at().compareTo(a.at())).map(Dated::brief).toList();
            }
        };
    }
}
