package com.app.office;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;

/** The coffee and water contract rules, without a database: the delivery day, the invoice, and what may still be confirmed. */
class OfficeSubscriptionRulesTests {

    @Test
    void deliveryDayFallsOnTheAgreedDayOfTheMonth() {
        assertEquals(LocalDate.of(2027, 1, 12), OfficeSubscriptionRules.deliveryDate(YearMonth.of(2027, 1), 12));
        assertEquals(LocalDate.of(2027, 2, 28), OfficeSubscriptionRules.deliveryDate(YearMonth.of(2027, 2), 28));
    }

    @Test
    void aDeliveryDayBeyondTheMonthIsClampedNotLost() {
        assertEquals(LocalDate.of(2027, 2, 28), OfficeSubscriptionRules.deliveryDate(YearMonth.of(2027, 2), 31));
        assertEquals(LocalDate.of(2027, 1, 1), OfficeSubscriptionRules.deliveryDate(YearMonth.of(2027, 1), 0));
    }

    @Test
    void thePeriodIsTheFirstDayOfTheMonthSoAMonthHasOneDelivery() {
        assertEquals(LocalDate.of(2027, 3, 1), OfficeSubscriptionRules.periodMonth(LocalDate.of(2027, 3, 27)));
    }

    @Test
    void onlyARunningContractRaisesOrders() {
        LocalDate start = LocalDate.of(2027, 1, 1);
        assertTrue(OfficeSubscriptionRules.covers("ACTIVE", start, null, LocalDate.of(2027, 1, 12)));
        assertFalse(OfficeSubscriptionRules.covers("PAUSED", start, null, LocalDate.of(2027, 1, 12)));
        assertFalse(OfficeSubscriptionRules.covers("ENDED", start, null, LocalDate.of(2027, 1, 12)));
        assertFalse(OfficeSubscriptionRules.covers("ACTIVE", start, null, LocalDate.of(2026, 12, 31)));
        assertFalse(OfficeSubscriptionRules.covers("ACTIVE", start, LocalDate.of(2027, 2, 28), LocalDate.of(2027, 3, 12)));
    }

    @Test
    void theOrderIsDueOnTheDayAndOnlyOnceAMonth() {
        LocalDate theTwelfth = LocalDate.of(2027, 1, 12);
        assertTrue(OfficeSubscriptionRules.dueThisMonth(12, theTwelfth, false));
        assertTrue(OfficeSubscriptionRules.dueThisMonth(12, LocalDate.of(2027, 1, 20), false), "a missed day is caught up in the same month");
        assertFalse(OfficeSubscriptionRules.dueThisMonth(12, LocalDate.of(2027, 1, 11), false));
        assertFalse(OfficeSubscriptionRules.dueThisMonth(12, theTwelfth, true), "a month is raised once");
    }

    @Test
    void theInvoiceIsForWhatArrivedAtTheAgreedPrice() {
        assertEquals(new BigDecimal("1200.00"), OfficeSubscriptionRules.invoiceAmount(40, new BigDecimal("30.00")));
        assertEquals(new BigDecimal("0.00"), OfficeSubscriptionRules.invoiceAmount(0, new BigDecimal("30.00")));
        assertEquals(new BigDecimal("735.00"), OfficeSubscriptionRules.invoiceAmount(35, new BigDecimal("21.00")));
    }

    @Test
    void aDeliveryIsConfirmedOrSkippedOnlyWhileItIsOpen() {
        assertTrue(OfficeSubscriptionRules.open("OPEN"));
        assertFalse(OfficeSubscriptionRules.open("CONFIRMED"));
        assertFalse(OfficeSubscriptionRules.open("SKIPPED"));
    }

    @Test
    void aQuantityHasToBeBelievable() {
        assertTrue(OfficeSubscriptionRules.believableQuantity(0, 40));
        assertTrue(OfficeSubscriptionRules.believableQuantity(38, 40));
        assertTrue(OfficeSubscriptionRules.believableQuantity(45, 40));
        assertFalse(OfficeSubscriptionRules.believableQuantity(-1, 40));
        assertFalse(OfficeSubscriptionRules.believableQuantity(400, 40), "a stray zero must not become an invoice");
    }
}
