package com.app.ai.application;

import com.app.ai.domain.ArabicText;
import com.app.ai.domain.Catalog;
import com.app.ai.domain.Catalog.Item;
import com.app.ai.domain.Catalog.Vendor;
import com.app.ai.domain.RuleBrain;
import com.app.ai.domain.RuleBrain.DraftItem;
import com.app.ai.domain.RuleBrain.DraftRequest;
import com.app.ai.domain.RuleBrain.Memory;
import com.app.ai.domain.RuleBrain.SaveUsual;
import com.app.ai.domain.StoredMessage;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Optional language-model assistant (app.ai.provider=anthropic): understands free conversation in any dialect.
 * It can only act through the tools below, which read the real catalog and the person's own saved orders, so it cannot invent restaurants,
 * items or prices. "prepare_order" produces a draft the person must confirm; no tool can place an order or take a payment.
 * Only the conversation, the menus and the person's usual orders are sent to the provider; no wallet, salary or personal data.
 */
@Component
@ConditionalOnProperty(name = "app.ai.provider", havingValue = "anthropic")
class LlmBrain {

    private static final String URL = "https://api.anthropic.com/v1/messages";
    private static final String SYSTEM = """
            You are the ordering assistant inside a company food-ordering app in Egypt. Reply in the language and dialect of the user
            (Egyptian Arabic if they write Egyptian Arabic), short and friendly. Use ONLY the tools to learn restaurants, menu items, prices and the
            user's usual orders; never invent any. To prepare an order call prepare_order, then tell the user to review the card and press the confirm
            button: you can never place or pay for an order yourself. Save a usual order only when the user teaches it (for example "every time from
            Beshendy I order 1 foul and 1 falafel") by calling save_usual_order. If an item is unavailable or not found, say so and suggest what exists.
            """;

    private final RestClient http;
    private final String apiKey;
    private final String model;

    LlmBrain(@Value("${app.ai.anthropic.api-key}") String apiKey, @Value("${app.ai.anthropic.model:claude-sonnet-5-5}") String model) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(40));
        this.http = RestClient.builder().requestFactory(factory).build();
        this.apiKey = apiKey;
        this.model = model;
    }

    private static final class State {
        DraftRequest draft;
        SaveUsual save;
    }

    @SuppressWarnings("unchecked")
    RuleBrain.Result respond(String message, List<StoredMessage> history, Catalog catalog, Memory memory, RuleBrain.DraftContext onScreen) {
        String shown = onScreen == null ? "" : "[The order card on the user's screen: vendor_id " + onScreen.vendorId() + ", items "
                + onScreen.items().stream().map(i -> i.itemId() + " x" + i.quantity()).collect(java.util.stream.Collectors.joining(", "))
                + ". If they ask to add or remove something, call prepare_order again with the full new list.]\n";
        List<Map<String, Object>> messages = conversation(history, shown + message);
        State state = new State();
        String finalText = "";
        for (int round = 0; round < 6; round++) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("max_tokens", 1024);
            body.put("system", SYSTEM);
            body.put("tools", tools());
            body.put("messages", messages);
            Map<String, Object> response = http.post().uri(URL).header("x-api-key", apiKey).header("anthropic-version", "2023-06-01")
                    .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(Map.class);
            List<Map<String, Object>> content = (List<Map<String, Object>>) response.get("content");
            if (!"tool_use".equals(response.get("stop_reason"))) {
                StringBuilder text = new StringBuilder();
                for (Map<String, Object> block : content) if ("text".equals(block.get("type"))) text.append(block.get("text"));
                finalText = text.toString().trim();
                break;
            }
            messages.add(Map.of("role", "assistant", "content", content));
            List<Map<String, Object>> results = new ArrayList<>();
            for (Map<String, Object> block : content) {
                if (!"tool_use".equals(block.get("type"))) continue;
                String output = runTool((String) block.get("name"), (Map<String, Object>) block.getOrDefault("input", Map.of()), catalog, memory, state);
                results.add(Map.of("type", "tool_result", "tool_use_id", block.get("id"), "content", output));
            }
            messages.add(Map.of("role", "user", "content", results));
        }
        if (finalText.isBlank()) throw new IllegalStateException("The language model returned no answer");
        return new RuleBrain.Result(ArabicText.hasArabic(message) ? "ar" : "en", finalText, List.of(), state.draft, state.save);
    }

    // ------------------------------------------------------------------ tools (read the real catalog only)

    @SuppressWarnings("unchecked")
    private String runTool(String name, Map<String, Object> input, Catalog catalog, Memory memory, State state) {
        try {
            switch (name) {
                case "list_restaurants" -> {
                    StringBuilder b = new StringBuilder();
                    for (Vendor v : catalog.vendors()) b.append(v.id()).append(" | ").append(v.name()).append(" | delivery ").append(v.deliveryFee().amount()).append(" EGP\n");
                    return b.length() == 0 ? "No restaurants are available." : b.toString();
                }
                case "get_menu" -> {
                    Vendor v = vendor(catalog, (String) input.get("vendor_id"));
                    StringBuilder b = new StringBuilder(v.name()).append("\n");
                    for (Item i : v.items()) b.append(i.itemId()).append(" | ").append(i.name()).append(" | ").append(i.price().amount()).append(" EGP | ")
                            .append(i.available() ? "available" : "UNAVAILABLE").append("\n");
                    return b.toString();
                }
                case "my_recent_orders" -> {
                    if (memory.recentOrders().isEmpty()) return "The user has no orders yet.";
                    StringBuilder b = new StringBuilder();
                    for (RuleBrain.OrderBrief o : memory.recentOrders()) {
                        b.append(o.vendorName()).append(" | ").append(o.status()).append(o.etaMinutes() == null ? "" : " | expected in about " + o.etaMinutes() + " minutes").append("\n");
                    }
                    return b.toString();
                }
                case "get_usual_order" -> {
                    Optional<RuleBrain.Usual> usual = input.get("vendor_id") != null ? memory.usual(UUID.fromString((String) input.get("vendor_id")))
                            : memory.usuals().stream().findFirst();
                    if (usual.isEmpty()) return "No usual or previous order is known.";
                    StringBuilder b = new StringBuilder("vendor_id " + usual.get().vendorId() + " (" + usual.get().source() + ")\n");
                    for (RuleBrain.UsualLine l : usual.get().lines()) {
                        b.append(l.itemId()).append(" | ").append(catalog.item(l.itemId()).map(Item::name).orElse("?")).append(" | x").append(l.quantity()).append("\n");
                    }
                    return b.toString();
                }
                case "prepare_order", "save_usual_order" -> {
                    Vendor v = vendor(catalog, (String) input.get("vendor_id"));
                    List<DraftItem> items = new ArrayList<>();
                    for (Map<String, Object> raw : (List<Map<String, Object>>) input.get("items")) {
                        UUID itemId = UUID.fromString((String) raw.get("item_id"));
                        Item item = v.items().stream().filter(i -> i.itemId().equals(itemId)).findFirst()
                                .orElseThrow(() -> new IllegalArgumentException("item " + itemId + " is not on the menu of " + v.name()));
                        if (!item.available()) return "Item " + item.name() + " is UNAVAILABLE; choose something else.";
                        int quantity = Math.max(1, Math.min(50, ((Number) raw.getOrDefault("quantity", 1)).intValue()));
                        items.add(new DraftItem(itemId, quantity));
                    }
                    if (items.isEmpty()) return "No items given.";
                    if (name.equals("prepare_order")) {
                        state.draft = new DraftRequest(v.id(), items);
                        return "Draft prepared for " + v.name() + ". Tell the user to review the price on the card and press the confirm button.";
                    }
                    state.save = new SaveUsual(v.id(), items);
                    return "Saved as the usual order at " + v.name() + ".";
                }
                default -> { return "Unknown tool."; }
            }
        } catch (RuntimeException e) {
            return "Error: " + e.getMessage();   // the model sees the problem and can correct itself
        }
    }

    private static Vendor vendor(Catalog catalog, String id) {
        return catalog.vendor(UUID.fromString(id)).orElseThrow(() -> new IllegalArgumentException("unknown vendor_id " + id));
    }

    private static List<Map<String, Object>> tools() {
        Map<String, Object> none = Map.of("type", "object", "properties", Map.of());
        Map<String, Object> vendorId = Map.of("type", "string", "description", "id of the restaurant");
        Map<String, Object> items = Map.of("type", "array", "items", Map.of("type", "object",
                "properties", Map.of("item_id", Map.of("type", "string"), "quantity", Map.of("type", "integer")), "required", List.of("item_id")));
        Map<String, Object> orderSchema = Map.of("type", "object", "properties", Map.of("vendor_id", vendorId, "items", items), "required", List.of("vendor_id", "items"));
        return List.of(
                Map.of("name", "list_restaurants", "description", "List the restaurants and cafes the user can order from.", "input_schema", none),
                Map.of("name", "get_menu", "description", "Get the menu (items, prices, availability) of one restaurant.",
                        "input_schema", Map.of("type", "object", "properties", Map.of("vendor_id", vendorId), "required", List.of("vendor_id"))),
                Map.of("name", "my_recent_orders", "description", "The user's latest orders with their status (sent, accepted, preparing, ready, delivered) and the delivery time the vendor gave on a call. Use it for 'where is my order'.", "input_schema", none),
                Map.of("name", "get_usual_order", "description", "Get the user's saved usual order or last order, optionally for one restaurant.",
                        "input_schema", Map.of("type", "object", "properties", Map.of("vendor_id", vendorId))),
                Map.of("name", "prepare_order", "description", "Prepare a draft order for the user to confirm. Never places the order.", "input_schema", orderSchema),
                Map.of("name", "save_usual_order", "description", "Remember this as the user's usual order at the restaurant, when they ask for it.", "input_schema", orderSchema));
    }

    /** The conversation must start with a user turn and alternate roles. */
    private static List<Map<String, Object>> conversation(List<StoredMessage> history, String message) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<StoredMessage> recent = history.size() > 10 ? history.subList(history.size() - 10, history.size()) : history;
        for (StoredMessage m : recent) {
            String role = m.role().equals("USER") ? "user" : "assistant";
            if (out.isEmpty() && role.equals("assistant")) continue;
            if (!out.isEmpty() && out.get(out.size() - 1).get("role").equals(role)) {
                out.set(out.size() - 1, Map.of("role", role, "content", out.get(out.size() - 1).get("content") + "\n" + m.text()));
            } else {
                out.add(new LinkedHashMap<>(Map.of("role", role, "content", m.text())));
            }
        }
        if (!out.isEmpty() && out.get(out.size() - 1).get("role").equals("user")) {
            out.set(out.size() - 1, Map.of("role", "user", "content", out.get(out.size() - 1).get("content") + "\n" + message));
        } else {
            out.add(new LinkedHashMap<>(Map.of("role", "user", "content", message)));
        }
        return out;
    }
}
