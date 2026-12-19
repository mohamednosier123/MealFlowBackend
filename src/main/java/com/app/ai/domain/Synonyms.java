package com.app.ai.domain;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

/** Words people use for the same thing (Egyptian Arabic, standard Arabic, English, transliterations), and number words. */
public final class Synonyms {

    private static final Map<String, String> KEY = new HashMap<>();
    private static final Set<String> FOOD = new HashSet<>();
    private static final Map<String, Integer> NUMBERS = new HashMap<>();
    private static final Map<String, String[]> IMPLIES = new HashMap<>();

    static {
        food("foul", "فول", "foul", "fool", "ful", "fuul");
        food("falafel", "طعمية", "طعميه", "فلافل", "falafel", "taamia", "tamiya", "tameya", "taameya", "ta3meya");
        food("potato", "بطاطس", "بطاطا", "بطاطس", "potato", "potatoes", "fries");
        food("tea", "شاي", "شاى", "tea");
        food("coffee", "قهوة", "قهوه", "coffee", "نسكافيه", "نسكافي", "nescafe");
        food("espresso", "اسبريسو", "إسبريسو", "espresso");
        food("cappuccino", "كابتشينو", "كابوتشينو", "cappuccino");
        food("latte", "لاتيه", "لاتي", "latte");
        food("juice", "عصير", "juice");
        food("orange", "برتقال", "orange");
        food("cheese", "جبنة", "جبنه", "جبن", "cheese");
        food("eggs", "بيض", "بيضة", "eggs", "egg", "omelette");
        food("bread", "عيش", "خبز", "bread");
        food("croissant", "كرواسون", "كروسان", "croissant");
        food("sandwich", "ساندوتش", "ساندويتش", "sandwich");
        food("water", "مياه", "ماء", "water", "مايه");
        // not food: names and generic words used to recognise vendors
        plain("beshendy", "بشندي", "beshendy", "bishandi", "beshandy", "بشندى");
        plain("corner", "كورنر", "corner");
        plain("coffee", "كوفي", "كافيه");
        plain("breakfast", "فطار", "فطور", "افطار", "breakfast");

        IMPLIES.put("espresso", new String[] {"coffee"});
        IMPLIES.put("cappuccino", new String[] {"coffee"});
        IMPLIES.put("latte", new String[] {"coffee"});

        number(1, "واحد", "واحدة", "واحده", "وحده", "one");
        number(2, "اتنين", "اثنين", "اتنان", "اثنان", "two");
        number(3, "تلاتة", "ثلاثة", "تلاته", "تلات", "ثلاث", "three");
        number(4, "اربعة", "أربعة", "اربعه", "اربع", "أربع", "four");
        number(5, "خمسة", "خمسه", "خمس", "five");
        number(6, "ستة", "سته", "ست", "six");
        number(7, "سبعة", "سبعه", "سبع", "seven");
        number(8, "تمانية", "ثمانية", "تمانيه", "ثمانيه", "تمن", "eight");
        number(9, "تسعة", "تسعه", "تسع", "nine");
        number(10, "عشرة", "عشره", "عشر", "ten");
    }

    private Synonyms() {}

    private static void food(String key, String... words) { plain(key, words); FOOD.add(key); }

    private static void plain(String key, String... words) {
        for (String w : words) KEY.put(ArabicText.normalize(w), key);
    }

    private static void number(int value, String... words) {
        for (String w : words) NUMBERS.put(ArabicText.normalize(w), value);
    }

    /** The canonical key of a normalised token: "الفول" and "foul" both become "foul". */
    public static String canon(String token) {
        String t = token;
        if (t.startsWith("وال") || t.startsWith("بال")) t = t.substring(1);
        if (t.startsWith("ال") && t.length() > 3) t = t.substring(2);
        if (!KEY.containsKey(t) && t.startsWith("و") && KEY.containsKey(t.substring(1))) t = t.substring(1);
        return KEY.getOrDefault(t, t);
    }

    public static boolean isFoodKey(String key) { return FOOD.contains(key); }

    /**
     * Like {@link #canon(String)} but forgives typing mistakes and spelling variants ("فوول", "falafil", "potatos"): an unknown word that is
     * one or two letters away from a known word (same first letter, at least four letters) is read as that word.
     */
    public static String canon(String token, Set<String> vocabulary) {
        String exact = canon(token);
        if (token.length() < 4 || number(token).isPresent() || KEY.containsValue(exact) || vocabulary.contains(exact)) return exact;
        int allowed = token.length() <= 6 ? 1 : 2;
        String best = null;
        int bestDistance = allowed + 1;
        for (String known : KEY.keySet()) {
            int d = distanceIfClose(token, known, allowed);
            if (d < bestDistance) { bestDistance = d; best = KEY.get(known); }
        }
        for (String known : vocabulary) {
            int d = distanceIfClose(token, known, allowed);
            if (d < bestDistance) { bestDistance = d; best = known; }
        }
        return best == null ? exact : best;
    }

    private static int distanceIfClose(String a, String b, int allowed) {
        if (b.length() < 3 || a.charAt(0) != b.charAt(0) || Math.abs(a.length() - b.length()) > allowed) return Integer.MAX_VALUE;
        int[] previous = new int[b.length() + 1], current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous; previous = current; current = swap;
        }
        return previous[b.length()];
    }

    public static Set<String> implied(String key) {
        String[] more = IMPLIES.get(key);
        return more == null ? Set.of() : Set.of(more);
    }

    /** Digits ("3") or number words ("تلاتة", "three"). */
    public static OptionalInt number(String token) {
        if (!token.isEmpty() && token.length() <= 3 && token.chars().allMatch(Character::isDigit)) return OptionalInt.of(Integer.parseInt(token));
        Integer n = NUMBERS.get(token);
        if (n == null && token.length() > 2 && token.startsWith("\u0648")) n = NUMBERS.get(token.substring(1));   // "وتلاته" = "و" + "تلاته"
        return n == null ? OptionalInt.empty() : OptionalInt.of(n);
    }
}
