package com.app.gifts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;

/**
 * The rules of gifts that need no database: which move each actor may make on a campaign, how the units and the money add up, and
 * when the reminder is due. Keeping them pure makes them easy to test.
 */
final class GiftRules {

    private GiftRules() {}

    enum Actor { ADMIN, PROVIDER }

    static final Set<String> OCCASIONS = Set.of("RAMADAN", "EID", "SHAM_EL_NESSIM", "BIRTHDAY", "OTHER");
    static final Set<String> SCOPES = Set.of("ALL", "DEPARTMENT", "LIST");

    private static final Set<Actor> P = Set.of(Actor.PROVIDER, Actor.ADMIN), A = Set.of(Actor.ADMIN);

    /**
     * Campaign lifecycle. The office boy (or an administrator acting for him) quotes; only the administrator approves a price, which
     * is also the moment the company is committed to the cost. COMPLETED can go back to RECEIVED so a hand-over recorded against the
     * wrong person can be undone.
     */
    private static final Map<String, Map<String, Set<Actor>>> CAMPAIGN = Map.of(
            "DRAFT", Map.of("QUOTED", P, "CANCELLED", A),
            "QUOTED", Map.of("APPROVED", A, "QUOTED", P, "DRAFT", A, "CANCELLED", A),
            "APPROVED", Map.of("RECEIVED", P, "CANCELLED", A),
            "RECEIVED", Map.of("COMPLETED", P),
            "COMPLETED", Map.of("RECEIVED", P));

    static boolean campaignMove(String from, String to, Actor actor) {
        return CAMPAIGN.getOrDefault(from, Map.of()).getOrDefault(to, Set.of()).contains(actor);
    }

    /** What has to be bought: one gift each, times however many people receive one. */
    static int totalQuantity(int recipientCount, int quantityPerRecipient) {
        return Math.max(recipientCount, 0) * Math.max(quantityPerRecipient, 1);
    }

    /** The supplier's total for the whole campaign, computed here so a client can never send a total that does not match its unit price. */
    static BigDecimal quoteTotal(BigDecimal unitPrice, int totalQuantity) {
        return money(unitPrice).multiply(BigDecimal.valueOf(Math.max(totalQuantity, 0))).setScale(2, RoundingMode.HALF_EVEN);
    }

    /** The platform's cut on the supplier side. The company pays the supplier's total; the supplier receives the total minus this. */
    static BigDecimal margin(BigDecimal total, BigDecimal rate) {
        if (total == null || rate == null || rate.signum() <= 0) return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_EVEN);
        return total.multiply(rate).setScale(2, RoundingMode.HALF_EVEN);
    }

    /**
     * When the administrator is reminded that the campaign still has no approved price: [leadDays] days before the delivery date, at
     * 9am in the company's zone, so it arrives at the start of a working day rather than at midnight.
     */
    static OffsetDateTime reminderDue(LocalDate deliveryDate, int leadDays, ZoneId zone) {
        LocalDate due = deliveryDate.minusDays(Math.max(leadDays, 0));
        return due.atTime(LocalTime.of(9, 0)).atZone(zone).toOffsetDateTime();
    }

    static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_EVEN);
    }
}
