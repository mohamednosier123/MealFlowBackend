package com.app.office;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The rules of Office Services that need no database: who may move an order or a request from one state to another, how a payment is
 * spread over what is owed, and which days a weekly or monthly statement covers. Keeping them pure makes them easy to test.
 */
final class OfficeRules {
    private OfficeRules() {}

    enum Actor { EMPLOYEE, PROVIDER, ADMIN }

    private static final Set<Actor> E = Set.of(Actor.EMPLOYEE), P = Set.of(Actor.PROVIDER, Actor.ADMIN), A = Set.of(Actor.ADMIN);
    private static final Set<Actor> EPA = Set.of(Actor.EMPLOYEE, Actor.PROVIDER, Actor.ADMIN), EA = Set.of(Actor.EMPLOYEE, Actor.ADMIN);
    /** The office boy who bought it, or an administrator acting for him: money going back is not the employee's move. */
    private static final Set<Actor> PA = Set.of(Actor.PROVIDER, Actor.ADMIN);

    /** Order lifecycle. An employee can cancel only until the kitchen (the office boy) starts preparing; delivery can also be confirmed by the employee. */
    private static final Map<String, Map<String, Set<Actor>>> ORDER = Map.of(
            "PENDING", Map.of("ACCEPTED", P, "REJECTED", P, "CANCELLED", EPA),
            "ACCEPTED", Map.of("PREPARING", P, "CANCELLED", EPA),
            "PREPARING", Map.of("READY_FOR_DELIVERY", P, "CANCELLED", P),
            "READY_FOR_DELIVERY", Map.of("OUT_FOR_DELIVERY", P, "DELIVERED", EPA, "CANCELLED", P),
            // Out for delivery is not a dead end: the office boy can still cancel it (the goods came back, the person
            // was not there), and the administrator can too. A state with no way out strands the order for good.
            "OUT_FOR_DELIVERY", Map.of("DELIVERED", EPA, "CANCELLED", P));

    /**
     * On-demand request lifecycle. PRICE_PROPOSED is "awaiting the employee's approval". Only the employee moves a request to APPROVED,
     * and any later change of price goes back through PRICE_PROPOSED.
     */
    private static final Map<String, Map<String, Set<Actor>>> REQUEST = Map.of(
            "REQUESTED", Map.of("UNDER_REVIEW", P, "REJECTED", P, "UNAVAILABLE", P, "CANCELLED", EPA),
            "UNDER_REVIEW", Map.of("PRICE_PROPOSED", P, "REJECTED", P, "UNAVAILABLE", P, "CANCELLED", EPA),
            "PRICE_PROPOSED", Map.of("APPROVED", E, "UNDER_REVIEW", E, "PRICE_PROPOSED", P, "REJECTED", P, "UNAVAILABLE", P, "CANCELLED", EPA),
            "APPROVED", Map.of("PURCHASING", P, "CANCELLED", EA),
            "PURCHASING", Map.of("READY", P, "PRICE_PROPOSED", P, "UNAVAILABLE", P),
            // Nothing else was possible from UNAVAILABLE, so a request nobody could source sat there for ever: the
            // employee closes his own, and an administrator closes any.
            "UNAVAILABLE", Map.of("CANCELLED", EA),
            // An item that was bought and delivered can still go back - wrong, damaged, not what was asked for - and the
            // money the office boy took for it then belongs to the employee again. That return is recorded, with its
            // reason, by the office boy who bought it or by an administrator; it is not a cancellation of something that
            // never happened.
            "READY", Map.of("DELIVERED", EPA),
            "DELIVERED", Map.of("RETURNED", PA));

    static boolean orderMove(String from, String to, Actor actor) { return allowed(ORDER, from, to, actor); }

    static boolean requestMove(String from, String to, Actor actor) { return allowed(REQUEST, from, to, actor); }

    private static boolean allowed(Map<String, Map<String, Set<Actor>>> table, String from, String to, Actor actor) {
        return table.getOrDefault(from, Map.of()).getOrDefault(to, Set.of()).contains(actor);
    }

    static boolean openOrder(String status) { return ORDER.containsKey(status); }

    // ---- payments

    record Outstanding(UUID chargeId, BigDecimal remaining) {}

    record Allocation(UUID chargeId, BigDecimal amount) {}

    /** Spreads a payment over the oldest charges first. [outstanding] must already be oldest first. Fails if the payment is more than what is owed. */
    static List<Allocation> allocate(BigDecimal payment, List<Outstanding> outstanding) {
        BigDecimal left = payment;
        List<Allocation> out = new ArrayList<>();
        for (Outstanding o : outstanding) {
            if (left.signum() == 0) break;
            if (o.remaining().signum() <= 0) continue;
            BigDecimal part = left.min(o.remaining());
            out.add(new Allocation(o.chargeId(), part));
            left = left.subtract(part);
        }
        if (left.signum() != 0) throw new IllegalArgumentException("PAYMENT_EXCEEDS_OUTSTANDING");
        return out;
    }

    // ---- statements

    record Period(LocalDate start, LocalDate end) {}

    /** The settlement period that contains [day]: a week starting on [weekStart] (Saturday in Egypt by default) or a calendar month. */
    static Period period(String kind, DayOfWeek weekStart, LocalDate day) {
        if ("MONTHLY".equals(kind)) return new Period(day.withDayOfMonth(1), day.with(TemporalAdjusters.lastDayOfMonth()));
        LocalDate start = day.with(TemporalAdjusters.previousOrSame(weekStart));
        return new Period(start, start.plusDays(6));
    }
}
