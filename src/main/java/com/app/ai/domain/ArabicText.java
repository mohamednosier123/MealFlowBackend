package com.app.ai.domain;

import java.util.List;

/** Text normalisation so Arabic, Egyptian Arabic and English can be compared: digits, diacritics and letter variants are unified. */
public final class ArabicText {

    private ArabicText() {}

    public static boolean hasArabic(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u0600' && c <= '\u06FF') return true;
        }
        return false;
    }

    public static String normalize(String input) {
        StringBuilder b = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= '\u0660' && c <= '\u0669') c = (char) ('0' + (c - '\u0660'));          // Arabic-Indic digits
            else if (c >= '\u06F0' && c <= '\u06F9') c = (char) ('0' + (c - '\u06F0'));     // Persian digits
            if ((c >= '\u064B' && c <= '\u065F') || c == '\u0670' || c == '\u0640') continue;   // diacritics, tatweel
            switch (c) {
                case '\u0623', '\u0625', '\u0622', '\u0671' -> c = '\u0627';   // alef variants -> alef
                case '\u0649' -> c = '\u064A';                                  // alef maksura -> yaa
                case '\u0629' -> c = '\u0647';                                  // taa marbuta -> haa
                case '\u0624' -> c = '\u0648';
                case '\u0626' -> c = '\u064A';
                default -> { }
            }
            b.append(Character.isLetterOrDigit(c) ? Character.toLowerCase(c) : ' ');
        }
        return b.toString().trim().replaceAll("\\s+", " ");
    }

    public static List<String> tokens(String s) {
        String n = normalize(s);
        return n.isEmpty() ? List.of() : List.of(n.split(" "));
    }
}
