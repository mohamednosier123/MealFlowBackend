package com.app.ai.domain;

import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Understands what the person says the vendor told them on a call (typed or spoken, Arabic or English): did the vendor confirm,
 * refuse, delay, change something, is it on the way or delivered, and in how many minutes. The app records this on the order.
 * It works on the person's own words: phone audio itself is never recorded or listened to.
 */
public final class CallAnalysis {

    public enum Outcome { CONFIRMED, REFUSED, DELAYED, CHANGED, ON_THE_WAY, DELIVERED, UNKNOWN }

    public record Result(Outcome outcome, Integer etaMinutes) {}

    private static final Set<String> MINUTE = Set.of("دقيقه", "دقايق", "دقائق", "دقيقتين", "min", "mins", "minute", "minutes");
    private static final Set<String> HOUR = Set.of("ساعه", "ساعات", "hour", "hours");
    private static final Set<String> REFUSED = Set.of("مفيش", "خلص", "خلصت", "خلصوا", "مقفول", "اعتذر", "رفض", "رفضوا", "cant", "cannot", "closed", "unavailable", "refused", "declined");
    private static final Set<String> DELAYED = Set.of("متاخر", "تاخير", "هيتاخر", "هتتاخر", "delayed", "late", "delay");
    private static final Set<String> CHANGED = Set.of("بدل", "بديل", "بدلا", "اتغير", "غير", "replace", "replaced", "instead", "substitute");
    private static final Set<String> DELIVERED = Set.of("وصل", "وصلت", "اتسلم", "استلمت", "delivered", "arrived");
    private static final Set<String> ON_THE_WAY = Set.of("خرج", "خرجت", "طالع", "نازل", "left", "coming", "way");
    private static final Set<String> CONFIRMED = Set.of("تمام", "اتاكد", "تاكيد", "استلم", "استلمنا", "موافق", "قبل", "قبلوا", "اتقبل", "اوكي", "ok", "okay", "confirmed", "accepted", "received", "got", "جاري", "بيحضروه", "بيحضروا");

    private CallAnalysis() {}

    public static Result analyze(String note) {
        String text = " " + ArabicText.normalize(note == null ? "" : note) + " ";
        text = text.replace(" مفيش مشكله ", " تمام ").replace(" no problem ", " ok ");     // "no problem" is good news
        List<String> tokens = List.of(text.trim().split(" "));
        Integer eta = eta(tokens);
        boolean onTheWay = anyIn(tokens, ON_THE_WAY) || text.contains(" في الطريق ") || text.contains(" علي الطريق ") || text.contains(" on the way ");
        Outcome outcome;
        if (anyIn(tokens, REFUSED)) outcome = Outcome.REFUSED;
        else if (anyIn(tokens, DELAYED)) outcome = Outcome.DELAYED;
        else if (anyIn(tokens, CHANGED)) outcome = Outcome.CHANGED;
        else if (anyIn(tokens, DELIVERED) && eta == null) outcome = Outcome.DELIVERED;
        else if (onTheWay) outcome = Outcome.ON_THE_WAY;
        else if (anyIn(tokens, CONFIRMED) || eta != null || anyIn(tokens, DELIVERED)) outcome = Outcome.CONFIRMED;
        else outcome = Outcome.UNKNOWN;
        return new Result(outcome, eta);
    }

    /** "20 دقيقة", "ربع ساعة", "نص ساعة", "ساعة ونص", "ساعتين", "in 2 hours". */
    private static Integer eta(List<String> t) {
        for (int i = 0; i < t.size(); i++) {
            String w = t.get(i);
            String next = i + 1 < t.size() ? t.get(i + 1) : "";
            if (w.equals("ربع") && HOUR.contains(next)) return 15;
            if ((w.equals("نص") || w.equals("نصف") || w.equals("half")) && HOUR.contains(next)) return 30;
            if (w.equals("ساعتين")) return 120;
            if (HOUR.contains(w) && (next.equals("ونص") || next.equals("ونصف"))) return 90;
            OptionalInt n = Synonyms.number(w);
            if (n.isPresent()) {
                if (MINUTE.contains(next)) return n.getAsInt();
                if (HOUR.contains(next)) return n.getAsInt() * 60;
            }
            if (w.equals("دقيقتين")) return 2;
        }
        for (int i = 0; i < t.size(); i++) if (t.get(i).equals("ساعه") || t.get(i).equals("hour")) return 60;
        return null;
    }

    private static boolean anyIn(List<String> tokens, Set<String> words) {
        for (String t : tokens) if (words.contains(t)) return true;
        return false;
    }
}
