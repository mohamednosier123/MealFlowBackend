package com.app.ai.domain;

import com.app.ai.domain.Catalog.Vendor;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Understands what a person wants from one message, in Arabic (including Egyptian), English or a mix.
 * Example: "ياباشا اوردر كل مره من مطعم بشندي ... وانت بتطلب ١ فول واحد طعميه" becomes SAVE_USUAL at Beshendy with 1 foul and 1 falafel.
 */
public final class AssistantNlu {

    public enum Intent { GREETING, VENDORS, MENU, PRICE, BUDGET, ORDER, ORDER_USUAL, SAVE_USUAL, ADD_ITEMS, REMOVE_ITEMS, ORDER_STATUS, CONFIRM, UNKNOWN }

    /** {@code keys} are the canonical words of the dish name the person typed, for example ["juice", "orange"]. */
    public record RequestedItem(String phrase, int quantity, List<String> keys) {}

    public record Parsed(Intent intent, String language, Vendor vendor, List<RequestedItem> items, BigDecimal budget) {}

    private static final Set<String> GENERIC_VENDOR_WORDS = Set.of("demo", "house", "restaurant", "مطعم", "cafe", "shop", "كافيه", "the");
    private static final Set<String> PREPOSITIONS = Set.of("من", "عند", "from", "at");
    private static final Set<String> BUDGET_WORDS = Set.of("تحت", "اقل", "حدود", "ميزانيه", "بميزانيه", "under", "below", "within", "budget", "max", "maximum", "less");
    private static final Set<String> CURRENCY = Set.of("جنيه", "جنية", "ج", "egp", "pounds", "pound", "le");
    private static final Set<String> PRICE_WORDS = Set.of("بكام", "سعر", "اسعار", "price", "prices", "cost");
    private static final Set<String> MENU_WORDS = Set.of("منيو", "menu", "قايمه", "قائمه");
    private static final Set<String> VENDOR_WORDS = Set.of("مطاعم", "restaurants", "restaurant", "places", "كافيهات");
    private static final Set<String> GREETING_WORDS = Set.of("مرحبا", "اهلا", "السلام", "سلام", "هاي", "hello", "hi", "hey", "help", "مساعده", "ساعدني", "صباح", "مساء");
    private static final Set<String> CONFIRM_WORDS = Set.of("تمام", "اكد", "اكده", "confirm", "yes", "ايوه", "اه", "موافق", "ok", "okay", "اوكي", "خلاص");
    private static final Set<String> ADD_WORDS = Set.of("زود", "زوده", "ضيف", "اضف", "اضيف", "كمان", "add", "also", "plus", "another", "more");
    private static final Set<String> REMOVE_WORDS = Set.of("شيل", "شيله", "امسح", "احذف", "بلاش", "remove", "delete", "without");
    private static final String[] STATUS_PHRASES = {"فين الاوردر", "فين الطلب", "وصل فين", "حاله الطلب", "حاله الاوردر", "اوردري فين", "طلبي فين", "اوردر فين",
            "where is my order", "order status", "my order status", "track my order", "where s my order"};
    private static final String[] USUAL_PHRASES = {"كل مره", "المعتاد", "معتاد", "زي العاده", "زي كل مره", "دايما", "علي العاده", "the usual", "as usual", "every time", "my usual", "usual"};

    private AssistantNlu() {}

    public static Parsed parse(String message, Catalog catalog) {
        String language = ArabicText.hasArabic(message) ? "ar" : "en";
        String text = ArabicText.normalize(message);
        List<String> tokens = text.isEmpty() ? List.of() : List.of(text.split(" "));
        Set<String> vocabulary = catalog.itemKeys();
        List<String> canon = tokens.stream().map(t -> Synonyms.canon(t, vocabulary)).toList();

        boolean[] vendorToken = new boolean[tokens.size()];
        Vendor vendor = findVendor(catalog, canon, tokens, vendorToken);
        List<RequestedItem> items = findItems(catalog, tokens, canon, vendorToken);
        BigDecimal budget = findBudget(tokens);

        boolean usual = false;
        String padded = " " + text + " ";
        for (String p : USUAL_PHRASES) if (padded.contains(" " + ArabicText.normalize(p) + " ")) { usual = true; break; }

        boolean status = false;
        for (String p : STATUS_PHRASES) if (padded.contains(" " + ArabicText.normalize(p) + " ")) { status = true; break; }
        boolean removeWord = anyIn(canon, REMOVE_WORDS) || padded.contains(" من غير ");
        boolean addWord = anyIn(canon, ADD_WORDS);

        Intent intent;
        if (status && items.isEmpty()) intent = Intent.ORDER_STATUS;
        else if (usual && !items.isEmpty()) intent = Intent.SAVE_USUAL;
        else if (usual) intent = Intent.ORDER_USUAL;
        else if (anyIn(canon, PRICE_WORDS) || (tokens.contains("كام") && !items.isEmpty()) || padded.contains(" how much ")) intent = items.isEmpty() ? Intent.UNKNOWN : Intent.PRICE;
        else if (budget != null && items.isEmpty()) intent = Intent.BUDGET;
        else if (!items.isEmpty() && removeWord) intent = Intent.REMOVE_ITEMS;
        else if (!items.isEmpty() && addWord) intent = Intent.ADD_ITEMS;
        else if (!items.isEmpty()) intent = Intent.ORDER;
        else if (anyIn(canon, MENU_WORDS) || (vendor != null && (padded.contains(" ايه في ") || padded.contains(" فيه ايه ") || padded.contains(" what s on ")))) intent = Intent.MENU;
        else if (vendor != null) intent = Intent.MENU;
        else if (anyIn(canon, VENDOR_WORDS) || padded.contains(" فين ")) intent = Intent.VENDORS;
        else if (anyIn(canon, GREETING_WORDS)) intent = Intent.GREETING;
        else if (anyIn(canon, CONFIRM_WORDS)) intent = Intent.CONFIRM;
        else intent = Intent.UNKNOWN;
        if (intent == Intent.PRICE && items.isEmpty()) intent = Intent.UNKNOWN;
        return new Parsed(intent, language, vendor, items, budget);
    }

    // ------------------------------------------------------------------ vendor

    private static Vendor findVendor(Catalog catalog, List<String> canon, List<String> tokens, boolean[] vendorToken) {
        Vendor best = null;
        int bestSize = 0;
        Set<String> present = Set.copyOf(canon);
        for (Vendor v : catalog.vendors()) {
            Set<String> keys = new java.util.HashSet<>();
            for (String t : ArabicText.tokens(v.name())) {
                String k = Synonyms.canon(t);
                if (k.length() >= 3 && !GENERIC_VENDOR_WORDS.contains(k)) keys.add(k);
            }
            if (!keys.isEmpty() && present.containsAll(keys) && keys.size() > bestSize) {
                best = v;
                bestSize = keys.size();
                java.util.Arrays.fill(vendorToken, false);
                int prep = -1;
                for (int i = 0; i < tokens.size(); i++) if (PREPOSITIONS.contains(tokens.get(i))) { prep = i; break; }
                for (int i = Math.max(prep + 1, 0); i < canon.size(); i++) if (keys.contains(canon.get(i))) vendorToken[i] = true;
                if (prep < 0 || !java.util.stream.IntStream.range(0, vendorToken.length).anyMatch(i -> vendorToken[i])) {
                    for (int i = 0; i < canon.size(); i++) if (keys.contains(canon.get(i))) vendorToken[i] = true;
                }
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ items

    private static List<RequestedItem> findItems(Catalog catalog, List<String> tokens, List<String> canon, boolean[] vendorToken) {
        Set<String> itemKeys = catalog.itemKeys();
        int n = tokens.size();
        boolean[] food = new boolean[n];
        for (int i = 0; i < n; i++) {
            String k = canon.get(i);
            food[i] = !vendorToken[i] && !Synonyms.number(tokens.get(i)).isPresent()
                    && (Synonyms.isFoodKey(k) || (k.length() >= 3 && itemKeys.contains(k)));
        }
        boolean[] used = new boolean[n];
        List<RequestedItem> items = new ArrayList<>();
        int i = 0;
        while (i < n) {
            if (!food[i]) { i++; continue; }
            int j = i;
            List<String> keys = new ArrayList<>();
            StringBuilder phrase = new StringBuilder();
            while (j < n && food[j]) {
                keys.add(canon.get(j));
                phrase.append(phrase.length() == 0 ? "" : " ").append(tokens.get(j));
                j++;
            }
            int quantity = 1;
            OptionalInt before = i > 0 && !used[i - 1] ? Synonyms.number(tokens.get(i - 1)) : OptionalInt.empty();
            OptionalInt after = j < n && !used[j] ? Synonyms.number(tokens.get(j)) : OptionalInt.empty();
            if (before.isPresent()) { quantity = before.getAsInt(); used[i - 1] = true; }
            else if (after.isPresent() && !isBudgetNumber(tokens, j)) { quantity = after.getAsInt(); used[j] = true; }
            items.add(new RequestedItem(phrase.toString(), Math.max(1, Math.min(quantity, 50)), keys));
            i = j;
        }
        return items;
    }

    private static boolean isBudgetNumber(List<String> tokens, int index) {
        return index + 1 < tokens.size() && CURRENCY.contains(tokens.get(index + 1));
    }

    // ------------------------------------------------------------------ budget

    private static BigDecimal findBudget(List<String> tokens) {
        for (int i = 0; i < tokens.size(); i++) {
            if (!BUDGET_WORDS.contains(tokens.get(i))) continue;
            for (int j = i + 1; j < Math.min(tokens.size(), i + 4); j++) {
                OptionalInt n = Synonyms.number(tokens.get(j));
                if (n.isPresent() && n.getAsInt() > 0) return BigDecimal.valueOf(n.getAsInt());
            }
        }
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (CURRENCY.contains(tokens.get(i + 1))) {
                OptionalInt n = Synonyms.number(tokens.get(i));
                if (n.isPresent() && n.getAsInt() > 0) return BigDecimal.valueOf(n.getAsInt());
            }
        }
        return null;
    }

    private static boolean anyIn(List<String> tokens, Set<String> words) {
        for (String t : tokens) if (words.contains(t)) return true;
        return false;
    }
}
