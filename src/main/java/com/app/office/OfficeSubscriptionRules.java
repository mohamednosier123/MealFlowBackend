package com.app.office;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;

/**
 * The rules of a coffee and water contract that need no database: which day of a month a contract delivers, what the company owes
 * for what actually arrived, and which deliveries may still be confirmed. Keeping them pure makes them easy to test.
 */
final class OfficeSubscriptionRules {
    private OfficeSubscriptionRules() {}

    /** A contract delivers on a day every month has, so February never loses its delivery. */
    static final int MAX_DAY = 28;

    /** The delivery date of [month] for a contract that delivers on [deliveryDay]. */
    static LocalDate deliveryDate(YearMonth month, int deliveryDay) {
        return month.atDay(Math.min(Math.max(deliveryDay, 1), MAX_DAY));
    }

    /** The first day of the month a delivery belongs to: one delivery per contract per month. */
    static LocalDate periodMonth(LocalDate day) { return day.withDayOfMonth(1); }

    /** True when the contract is running on [day]. A paused or ended contract raises nothing. */
    static boolean covers(String status, LocalDate startsOn, LocalDate endsOn, LocalDate day) {
        if (!"ACTIVE".equals(status)) return false;
        if (day.isBefore(startsOn)) return false;
        return endsOn == null || !day.isAfter(endsOn);
    }

    /** True when this month's order is due: the contract's day has come and this month has no delivery yet. */
    static boolean dueThisMonth(int deliveryDay, LocalDate today, boolean monthAlreadyRaised) {
        return !monthAlreadyRaised && today.getDayOfMonth() >= Math.min(Math.max(deliveryDay, 1), MAX_DAY);
    }

    /** What the company owes for a delivery: the quantity that actually arrived at the agreed price. */
    static BigDecimal invoiceAmount(int deliveredQuantity, BigDecimal unitPrice) {
        return unitPrice.multiply(BigDecimal.valueOf(deliveredQuantity)).setScale(2, RoundingMode.HALF_EVEN);
    }

    /** A delivery is confirmed or skipped once, and only while it is open. */
    static boolean open(String deliveryStatus) { return "OPEN".equals(deliveryStatus); }

    /**
     * A confirmed quantity has to be believable: nothing negative, and not many times the contract. A typo of one extra zero
     * would otherwise turn into an invoice the company has to chase.
     */
    static boolean believableQuantity(int delivered, int ordered) {
        return delivered >= 0 && delivered <= Math.max(ordered * 3, ordered + 10);
    }
}
