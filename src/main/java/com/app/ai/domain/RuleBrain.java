package com.app.ai.domain;

import com.app.ai.domain.AssistantNlu.Intent;
import com.app.ai.domain.AssistantNlu.Parsed;
import com.app.ai.domain.AssistantNlu.RequestedItem;
import com.app.ai.domain.Catalog.Item;
import com.app.ai.domain.Catalog.Vendor;
import com.app.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The assistant that works without any external service. It answers only from the real catalog and the person's own order
 * history, prepares draft orders, and never submits anything: the person must press the confirm button.
 */
public final class RuleBrain {

    public enum Source { SAVED, LAST_ORDER }

    public record UsualLine(UUID itemId, int quantity) {}

    public record Usual(UUID vendorId, List<UsualLine> lines, Source source) {}

    /** What the assistant remembers about this person: a usual order they saved, or else their last order, per vendor. */
    public interface Memory {
        Optional<Usual> usual(UUID vendorId);
        List<Usual> usuals();

        /** The person's most recent orders, newest first, for "where is my order". */
        default List<OrderBrief> recentOrders() { return List.of(); }
    }

    /** {@code etaMinutes} comes from what the vendor said on a call (null when unknown). */
    public record OrderBrief(String vendorName, String status, Integer etaMinutes) {}

    /** The draft the person is looking at, so "add one more falafel" or "remove the foul" can change it. */
    public record DraftContext(UUID vendorId, List<DraftItem> items) {}

    public record DraftItem(UUID itemId, int quantity) {}

    public record DraftRequest(UUID vendorId, List<DraftItem> items) {}

    public record SaveUsual(UUID vendorId, List<DraftItem> items) {}

    public record Result(String language, String text, List<String> quickReplies, DraftRequest draft, SaveUsual save) {}

    private RuleBrain() {}

    public static Result respond(String message, Catalog catalog, Memory memory) {
        return respond(message, catalog, memory, null);
    }

    public static Result respond(String message, Catalog catalog, Memory memory, DraftContext draft) {
        Parsed p = AssistantNlu.parse(message, catalog);
        boolean ar = p.language().equals("ar");
        return switch (p.intent()) {
            case GREETING -> greeting(ar);
            case VENDORS -> vendors(catalog, ar);
            case MENU -> p.vendor() == null ? vendors(catalog, ar) : menu(p.vendor(), ar);
            case PRICE -> price(p, catalog, ar);
            case BUDGET -> budget(p, catalog, ar);
            case ORDER -> order(message, p, catalog, ar);
            case ADD_ITEMS -> draft == null ? order(message, p, catalog, ar) : editDraft(p, catalog, draft, true, ar);
            case REMOVE_ITEMS -> draft == null ? reply(ar, ar ? "مفيش أوردر جاهز أشيل منه. قولي تطلب إيه الأول." : "There is no order to remove from. Tell me what to order first.")
                    : editDraft(p, catalog, draft, false, ar);
            case ORDER_STATUS -> orderStatus(memory, ar);
            case SAVE_USUAL -> saveUsual(p, catalog, ar);
            case ORDER_USUAL -> orderUsual(p, catalog, memory, ar);
            case CONFIRM -> reply(ar, ar ? "علشان أبعت الطلب اضغط «تأكيد الطلب» على الكارت." : "To send the order, press \"Place order\" on the card.");
            case UNKNOWN -> unknown(ar);
        };
    }

    // ------------------------------------------------------------------ simple answers

    private static Result greeting(boolean ar) {
        return result(ar,
                ar ? "أهلاً بيك! أنا مساعدك للطلب. قولي تطلب إيه، مثلاً «عايز 1 فول و2 طعمية من بشندي» أو «اطلب المعتاد»، وأنا أجهزلك الأوردر وإنت تأكده."
                        : "Hi! I help you order. Tell me what you want, for example \"I want 1 foul and 2 falafel from Beshendy\" or \"order my usual\", and I will prepare it for you to confirm.",
                List.of(ar ? "المطاعم" : "Restaurants", ar ? "اطلب المعتاد" : "Order my usual", ar ? "عايز حاجة تحت 50 جنيه" : "Something under 50 EGP"));
    }

    private static Result unknown(boolean ar) {
        return result(ar,
                ar ? "مافهمتش قصدك. جرب مثلاً: «عايز 2 فول من بشندي» أو «منيو بشندي» أو «اطلب المعتاد»."
                        : "I did not get that. Try: \"I want 2 foul from Beshendy\", \"menu of Beshendy\" or \"order my usual\".",
                List.of(ar ? "المطاعم" : "Restaurants"));
    }

    private static Result vendors(Catalog catalog, boolean ar) {
        if (catalog.vendors().isEmpty()) return reply(ar, ar ? "مفيش مطاعم متاحة دلوقتي." : "No restaurants are available right now.");
        StringBuilder b = new StringBuilder(ar ? "دي الأماكن المتاحة:" : "These places are available:");
        List<String> quick = new ArrayList<>();
        for (Vendor v : catalog.vendors()) {
            b.append("\n• ").append(v.name()).append(ar ? " (التوصيل " : " (delivery ").append(money(v.deliveryFee(), ar)).append(")");
            quick.add(ar ? "منيو " + v.name() : "Menu of " + v.name());
        }
        return result(ar, b.toString(), quick.stream().limit(4).toList());
    }

    private static Result menu(Vendor v, boolean ar) {
        StringBuilder b = new StringBuilder(ar ? "منيو " : "Menu of ").append(v.name()).append(":");
        for (Item i : v.items()) {
            b.append("\n• ").append(i.name()).append(": ").append(money(i.price(), ar));
            if (!i.available()) b.append(ar ? " (غير متاح)" : " (unavailable)");
        }
        List<String> quick = new ArrayList<>();
        v.items().stream().filter(Item::available).findFirst().ifPresent(first ->
                quick.add(ar ? "عايز 1 " + first.name() + " من " + v.name() : "I want 1 " + first.name() + " from " + v.name()));
        quick.add(ar ? "اطلب المعتاد من " + v.name() : "Order my usual from " + v.name());
        return result(ar, b.toString(), quick);
    }

    private static Result price(Parsed p, Catalog catalog, boolean ar) {
        StringBuilder b = new StringBuilder();
        for (RequestedItem wanted : p.items()) {
            for (Vendor v : vendorsToSearch(p, catalog)) {
                ItemMatcher.match(wanted, v.items()).ifPresent(i -> {
                    if (b.length() > 0) b.append("\n");
                    b.append("• ").append(i.name()).append(ar ? " في " : " at ").append(v.name()).append(": ").append(money(i.price(), ar));
                });
            }
        }
        return b.length() == 0 ? notFound(ar) : reply(ar, b.toString());
    }

    private static Result budget(Parsed p, Catalog catalog, boolean ar) {
        String amount = p.budget().stripTrailingZeros().toPlainString();
        StringBuilder b = new StringBuilder();
        int count = 0;
        for (Vendor v : vendorsToSearch(p, catalog)) {
            for (Item i : v.items().stream().filter(Item::available).filter(i -> i.price().amount().compareTo(p.budget()) <= 0)
                    .sorted(Comparator.comparing((Item i) -> i.price().amount()).thenComparing(Item::name)).limit(4).toList()) {
                b.append("\n• ").append(i.name()).append(ar ? " من " : " from ").append(v.name()).append(": ").append(money(i.price(), ar));
                count++;
            }
        }
        if (count == 0) return reply(ar, ar ? "مفيش حاجة في حدود " + amount + " جنيه." : "Nothing is available within " + amount + " EGP.");
        return reply(ar, (ar ? "ده المتاح في حدود " + amount + " جنيه:" : "Available within " + amount + " EGP:") + b);
    }

    // ------------------------------------------------------------------ orders

    private record Resolved(Item item, int quantity) {}

    private record Resolution(Vendor vendor, List<Resolved> found, List<String> notFound, List<String> unavailable) {}

    private static Resolution resolve(Vendor vendor, List<RequestedItem> wanted) {
        Map<UUID, Resolved> found = new LinkedHashMap<>();
        List<String> notFound = new ArrayList<>(), unavailable = new ArrayList<>();
        for (RequestedItem w : wanted) {
            Optional<Item> match = ItemMatcher.match(w, vendor.items());
            if (match.isEmpty()) { notFound.add(w.phrase()); continue; }
            Item item = match.get();
            if (!item.available()) { unavailable.add(item.name()); continue; }
            found.merge(item.itemId(), new Resolved(item, w.quantity()), (a, b) -> new Resolved(a.item(), a.quantity() + b.quantity()));
        }
        return new Resolution(vendor, List.copyOf(found.values()), notFound, unavailable);
    }

    /** The vendor the person means: the one they named, or the only vendor that has everything they asked for. */
    private sealed interface Choice permits Chosen, Ambiguous, Nothing {}
    private record Chosen(Resolution resolution) implements Choice {}
    private record Ambiguous(List<Vendor> vendors) implements Choice {}
    private record Nothing(Resolution closest) implements Choice {}

    private static Choice choose(Parsed p, Catalog catalog) {
        if (p.vendor() != null) return new Chosen(resolve(p.vendor(), p.items()));
        List<Resolution> all = catalog.vendors().stream().map(v -> resolve(v, p.items())).toList();
        List<Resolution> complete = all.stream().filter(r -> r.notFound().isEmpty() && r.unavailable().isEmpty() && !r.found().isEmpty()).toList();
        if (complete.size() == 1) return new Chosen(complete.get(0));
        if (complete.size() > 1) return new Ambiguous(complete.stream().map(Resolution::vendor).toList());
        Optional<Resolution> closest = all.stream().filter(r -> !r.found().isEmpty() || !r.unavailable().isEmpty())
                .max(Comparator.comparingInt((Resolution r) -> r.found().size()).thenComparingInt(r -> r.unavailable().size()));
        return closest.<Choice>map(Nothing::new).orElseGet(() -> new Nothing(null));
    }

    private static Result order(String message, Parsed p, Catalog catalog, boolean ar) {
        Choice choice = choose(p, catalog);
        if (choice instanceof Ambiguous a) {
            List<String> quick = a.vendors().stream().map(v -> message + (ar ? " من " : " from ") + v.name()).toList();
            return result(ar, ar ? "الأصناف دي موجودة في أكتر من مكان. تطلب من مين؟" : "These items are available in more than one place. Which one?", quick);
        }
        Resolution r = choice instanceof Chosen c ? c.resolution() : ((Nothing) choice).closest();
        if (r == null || (r.found().isEmpty() && r.unavailable().isEmpty())) return notFound(ar);
        String problems = problems(r, ar);
        if (r.found().isEmpty()) return reply(ar, (ar ? "مفيش حاجة أقدر أجهزها من " + r.vendor().name() + "." : "I cannot prepare anything from " + r.vendor().name() + ".") + problems);

        List<DraftItem> items = r.found().stream().map(x -> new DraftItem(x.item().itemId(), x.quantity())).toList();
        String text = (ar ? "تمام، جهزتلك أوردر من " + r.vendor().name() + ": " + list(r.found(), ar) + ". راجع الحساب في الكارت واضغط «تأكيد الطلب»."
                : "Done, I prepared an order from " + r.vendor().name() + ": " + list(r.found(), ar) + ". Check the price on the card and press \"Place order\".") + problems;
        String save = (ar ? "اوردر كل مره من " : "my usual order from ") + r.vendor().name() + ": " + r.found().stream().map(x -> x.quantity() + " " + x.item().name()).collect(java.util.stream.Collectors.joining(ar ? " و " : " and "));
        return new Result(p.language(), text, List.of(save), new DraftRequest(r.vendor().id(), items), null);
    }

    /** "Add one more falafel" / "remove the foul" applied to the order card the person is looking at. */
    private static Result editDraft(Parsed p, Catalog catalog, DraftContext draft, boolean add, boolean ar) {
        Optional<Vendor> vendor = catalog.vendor(draft.vendorId());
        if (vendor.isEmpty()) return notFound(ar);
        Map<UUID, Integer> quantities = new java.util.LinkedHashMap<>();
        for (DraftItem i : draft.items()) quantities.put(i.itemId(), i.quantity());
        Resolution r = resolve(vendor.get(), p.items());
        for (Resolved x : r.found()) {
            if (add) quantities.merge(x.item().itemId(), x.quantity(), Integer::sum);
            else quantities.remove(x.item().itemId());
        }
        if (r.found().isEmpty()) return reply(ar, (ar ? "مالقيتش الصنف ده في الأوردر." : "I could not find that item.") + problems(r, ar));
        if (quantities.isEmpty()) return reply(ar, ar ? "تمام، شيلت كل الأصناف. قولي تطلب إيه." : "Done, the order is empty now. Tell me what you want.");
        List<DraftItem> items = quantities.entrySet().stream().map(e -> new DraftItem(e.getKey(), e.getValue())).toList();
        String lead = add ? (ar ? "تمام، ضفت " : "Done, I added ") : (ar ? "تمام، شيلت " : "Done, I removed ");
        String what = r.found().stream().map(x -> add ? x.quantity() + "× " + x.item().name() : x.item().name()).collect(java.util.stream.Collectors.joining(ar ? "، " : ", "));
        return new Result(p.language(), lead + what + (ar ? ". راجع الحساب الجديد واضغط «تأكيد الطلب»." : ". Check the new price and press \"Place order\".") + problems(r, ar),
                List.of(), new DraftRequest(vendor.get().id(), items), null);
    }

    private static Result orderStatus(Memory memory, boolean ar) {
        List<OrderBrief> orders = memory.recentOrders();
        if (orders.isEmpty()) return reply(ar, ar ? "مفيش أوردرات سابقة. قولي تطلب إيه وأنا أجهزهولك." : "You have no orders yet. Tell me what you want and I will prepare it.");
        OrderBrief o = orders.get(0);
        String state = switch (o.status()) {
            case "SUBMITTED" -> ar ? "اتبعت للمطعم وبنستنى يقبله" : "was sent and is waiting for the vendor to accept";
            case "ACCEPTED" -> ar ? "المطعم قبله" : "was accepted by the vendor";
            case "PREPARING" -> ar ? "بيتحضر دلوقتي" : "is being prepared";
            case "READY" -> ar ? "جاهز" : "is ready";
            case "DELIVERED" -> ar ? "اتسلم" : "was delivered";
            case "REJECTED" -> ar ? "المطعم رفضه" : "was rejected by the vendor";
            case "CANCELLED" -> ar ? "اتلغى" : "was cancelled";
            case "SHARED" -> ar ? "اتحول لأوردر مشترك" : "became a shared order";
            default -> o.status();
        };
        String eta = o.etaMinutes() == null ? "" : (ar ? " والوقت المتوقع حوالي " + o.etaMinutes() + " دقيقة." : " Expected in about " + o.etaMinutes() + " minutes.");
        return reply(ar, (ar ? "آخر أوردر من " + o.vendorName() + ": " + state + "." : "Your last order from " + o.vendorName() + " " + state + ".") + eta);
    }

    private static Result saveUsual(Parsed p, Catalog catalog, boolean ar) {
        Choice choice = choose(p, catalog);
        if (choice instanceof Ambiguous a) {
            return result(ar, ar ? "عايز أحفظه كمعتاد من أنهي مكان؟" : "Which place should I save it for?",
                    a.vendors().stream().map(v -> (ar ? "اوردر كل مره من " : "my usual order from ") + v.name() + ": "
                            + p.items().stream().map(i -> i.quantity() + " " + i.phrase()).collect(java.util.stream.Collectors.joining(" "))).toList());
        }
        Resolution r = choice instanceof Chosen c ? c.resolution() : ((Nothing) choice).closest();
        if (r == null || r.found().isEmpty()) return notFound(ar);
        List<DraftItem> items = r.found().stream().map(x -> new DraftItem(x.item().itemId(), x.quantity())).toList();
        String v = r.vendor().name();
        String text = ar ? "تمام يا باشا، حفظت أوردرك المعتاد من " + v + ": " + list(r.found(), ar) + ". أي وقت قولي «اطلب المعتاد من " + v + "»."
                : "Done, I saved your usual order from " + v + ": " + list(r.found(), ar) + ". Any time, say \"order my usual from " + v + "\".";
        return new Result(p.language(), text + problems(r, ar), List.of(ar ? "اطلب المعتاد من " + v : "Order my usual from " + v), null,
                new SaveUsual(r.vendor().id(), items));
    }

    private static Result orderUsual(Parsed p, Catalog catalog, Memory memory, boolean ar) {
        Optional<Usual> usual;
        if (p.vendor() != null) {
            usual = memory.usual(p.vendor().id());
        } else {
            List<Usual> all = memory.usuals();
            if (all.size() > 1) {
                List<String> quick = all.stream().map(u -> catalog.vendor(u.vendorId())).flatMap(Optional::stream)
                        .map(v -> (ar ? "اطلب المعتاد من " : "Order my usual from ") + v.name()).toList();
                return result(ar, ar ? "عندك معتاد في أكتر من مكان. تطلب من مين؟" : "You have a usual in more than one place. Which one?", quick);
            }
            usual = all.stream().findFirst();
        }
        if (usual.isEmpty()) {
            return reply(ar, ar ? "مفيش أوردر معتاد متسجل. قولي مثلاً «اوردر كل مرة من بشندي 1 فول 1 طعمية» وأنا أحفظه."
                    : "I do not have a usual order saved yet. Tell me, for example, \"my usual order from Beshendy: 1 foul 1 falafel\", and I will remember it.");
        }
        Usual u = usual.get();
        Optional<Vendor> vendor = catalog.vendor(u.vendorId());
        if (vendor.isEmpty()) return notFound(ar);
        List<Resolved> found = new ArrayList<>();
        List<String> gone = new ArrayList<>();
        for (UsualLine l : u.lines()) {
            Optional<Item> item = vendor.get().items().stream().filter(i -> i.itemId().equals(l.itemId())).findFirst();
            if (item.isPresent() && item.get().available()) found.add(new Resolved(item.get(), l.quantity()));
            else gone.add(item.map(Item::name).orElse("?"));
        }
        if (found.isEmpty()) return reply(ar, ar ? "الأصناف المعتادة دي مش متاحة دلوقتي في " + vendor.get().name() + "." : "Your usual items are not available at " + vendor.get().name() + " right now.");
        String v = vendor.get().name();
        String lead = u.source() == Source.SAVED
                ? (ar ? "تمام، ده أوردرك المعتاد من " : "Done, this is your usual order from ")
                : (ar ? "تمام، ده زي آخر مرة طلبت من " : "Done, this is the same as your last order from ");
        String text = lead + v + ": " + list(found, ar) + (ar ? ". راجع الحساب واضغط «تأكيد الطلب»." : ". Check the price and press \"Place order\".")
                + (gone.isEmpty() ? "" : (ar ? " مش متاح دلوقتي: " : " Not available now: ") + String.join(", ", gone));
        return new Result(ar ? "ar" : "en", text, List.of(), new DraftRequest(u.vendorId(), found.stream().map(x -> new DraftItem(x.item().itemId(), x.quantity())).toList()), null);
    }

    // ------------------------------------------------------------------ helpers

    private static List<Vendor> vendorsToSearch(Parsed p, Catalog catalog) {
        return p.vendor() != null ? List.of(p.vendor()) : catalog.vendors();
    }

    private static String problems(Resolution r, boolean ar) {
        String s = "";
        if (!r.notFound().isEmpty()) s += (ar ? " مالقيتش: " : " Not found: ") + String.join(ar ? "، " : ", ", r.notFound()) + ".";
        if (!r.unavailable().isEmpty()) s += (ar ? " مش متاح دلوقتي: " : " Not available now: ") + String.join(ar ? "، " : ", ", r.unavailable()) + ".";
        return s;
    }

    private static String list(List<Resolved> items, boolean ar) {
        return items.stream().map(x -> x.quantity() + "× " + x.item().name()).collect(java.util.stream.Collectors.joining(ar ? "، " : ", "));
    }

    private static Result notFound(boolean ar) {
        return result(ar, ar ? "مالقيتش الأصناف دي في المنيو. قولي «المطاعم» وأنا أوريك المتاح." : "I could not find those items on the menus. Say \"restaurants\" and I will show what is available.",
                List.of(ar ? "المطاعم" : "Restaurants"));
    }

    private static String money(Money m, boolean ar) {
        BigDecimal a = m.amount().stripTrailingZeros();
        return a.toPlainString() + (ar ? " جنيه" : " EGP");
    }

    private static Result reply(boolean ar, String text) { return result(ar, text, List.of()); }

    private static Result result(boolean ar, String text, List<String> quick) {
        return new Result(ar ? "ar" : "en", text, quick, null, null);
    }
}
