package com.app.payment;

import java.util.Locale;

/**
 * What a settlement pays for. A supplier is settled by kind, and two kinds never share one settlement: a meal, a box of
 * tea and sugar, a repair, a gift campaign and a catered event are five different bills, even when the same supplier
 * sells two of them.
 *
 * <p>The kind is read from the sources a settlement collects: an order and a shared order are the restaurant's meals,
 * a gift campaign is {@link #GIFTS}, a catered event is {@link #CATERING}, a finished and paid repair is
 * {@link #MAINTENANCE}, and a purchase of office supplies from a registered supplier is {@link #SUPPLIES}.
 */
enum SettlementKind {

    /** Food an employee ordered from a restaurant or a coffee shop: the ordinary order and the shared one. */
    ORDERS,
    /** Office stock bought from a registered supplier: tea, sugar, paper, desk supplies. */
    SUPPLIES,
    /** A workshop's finished jobs, at the price that was approved for each one. */
    MAINTENANCE,
    /** A gift campaign, at the total the supplier quoted and the company approved. */
    GIFTS,
    /** A catered event, at the total of the offer the company chose. */
    CATERING;

    /** The kind of the source a settlement row points at. A source nothing knows is a bug, not a default. */
    static SettlementKind ofSource(String sourceType) {
        String source = sourceType == null ? "" : sourceType.trim().toUpperCase(Locale.ROOT);
        return switch (source) {
            case "ORDER", "GROUP" -> ORDERS;
            case "SUPPLIES" -> SUPPLIES;
            case "MAINTENANCE" -> MAINTENANCE;
            case "GIFT" -> GIFTS;
            case "CATERING" -> CATERING;
            default -> throw new IllegalArgumentException("Unknown settlement source: " + sourceType);
        };
    }

    /**
     * The kind a request asks for. A request that names none is the restaurant's meals, which is what every client sent
     * before the kinds existed. A kind that does not exist is refused here, instead of quietly becoming meals and
     * booking food money under a label that says otherwise.
     */
    static SettlementKind parse(String raw) {
        if (raw == null || raw.isBlank()) return ORDERS;
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("SETTLEMENT_KIND_INVALID: " + raw.trim());
        }
    }

    /**
     * True when the settlement is built from a period of sources, which is the case finance creates by hand. A gift
     * campaign and a catered event are billed by the flow that owns them (approving the quote, receiving the food), so
     * they are never collected here - the campaign and the event know their own money.
     */
    boolean periodBased() {
        return this == ORDERS || this == MAINTENANCE || this == SUPPLIES;
    }
}
