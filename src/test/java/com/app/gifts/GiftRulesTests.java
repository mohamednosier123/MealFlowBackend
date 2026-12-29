package com.app.gifts;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/** The gift rules that need no database: who may move a campaign, how the money adds up, when the reminder is due. */
class GiftRulesTests {

    private static final GiftRules.Actor ADMIN = GiftRules.Actor.ADMIN;
    private static final GiftRules.Actor PROVIDER = GiftRules.Actor.PROVIDER;

    @Test
    void onlyAnAdministratorApprovesAPrice() {
        assertThat(GiftRules.campaignMove("QUOTED", "APPROVED", ADMIN)).isTrue();
        assertThat(GiftRules.campaignMove("QUOTED", "APPROVED", PROVIDER)).isFalse();
    }

    @Test
    void theOfficeBoyQuotesAndTheAdministratorMayAlsoQuoteForHim() {
        assertThat(GiftRules.campaignMove("DRAFT", "QUOTED", PROVIDER)).isTrue();
        assertThat(GiftRules.campaignMove("DRAFT", "QUOTED", ADMIN)).isTrue();
        // a second quote while one is open is allowed: it supersedes the open one
        assertThat(GiftRules.campaignMove("QUOTED", "QUOTED", PROVIDER)).isTrue();
    }

    @Test
    void nothingIsReceivedBeforeItIsApprovedAndNothingIsHandedOutBeforeItIsReceived() {
        assertThat(GiftRules.campaignMove("QUOTED", "RECEIVED", PROVIDER)).isFalse();
        assertThat(GiftRules.campaignMove("APPROVED", "RECEIVED", PROVIDER)).isTrue();
        assertThat(GiftRules.campaignMove("APPROVED", "COMPLETED", PROVIDER)).isFalse();
        assertThat(GiftRules.campaignMove("RECEIVED", "COMPLETED", PROVIDER)).isTrue();
    }

    @Test
    void aHandoverCanBeUndoneButACancelledCampaignIsFinished() {
        assertThat(GiftRules.campaignMove("COMPLETED", "RECEIVED", PROVIDER)).isTrue();
        assertThat(GiftRules.campaignMove("CANCELLED", "DRAFT", ADMIN)).isFalse();
        assertThat(GiftRules.campaignMove("CANCELLED", "APPROVED", ADMIN)).isFalse();
    }

    @Test
    void theSupplierIsAskedForOneGiftPerPerson() {
        assertThat(GiftRules.totalQuantity(120, 1)).isEqualTo(120);
        assertThat(GiftRules.totalQuantity(40, 2)).isEqualTo(80);
        assertThat(GiftRules.totalQuantity(0, 1)).isZero();
    }

    @Test
    void theTotalComesFromTheUnitPriceAndTheQuantity() {
        assertThat(GiftRules.quoteTotal(new BigDecimal("250"), 120)).isEqualByComparingTo("30000.00");
        // the unit price is money first (12.345 -> 12.34, half-to-even), then multiplied, so the total can never carry a fraction of a piastre
        assertThat(GiftRules.quoteTotal(new BigDecimal("12.345"), 3)).isEqualByComparingTo("37.02");
        assertThat(GiftRules.quoteTotal(new BigDecimal("100"), 0)).isEqualByComparingTo("0.00");
    }

    @Test
    void thePlatformMarginComesOffTheSupplierSide() {
        BigDecimal total = new BigDecimal("30000.00");
        BigDecimal margin = GiftRules.margin(total, new BigDecimal("0.08"));
        assertThat(margin).isEqualByComparingTo("2400.00");
        assertThat(total.subtract(margin)).isEqualByComparingTo("27600.00");   // what the supplier is paid
        assertThat(GiftRules.margin(total, BigDecimal.ZERO)).isEqualByComparingTo("0.00");
        assertThat(GiftRules.margin(total, null)).isEqualByComparingTo("0.00");
    }

    @Test
    void theReminderIsDueInTheMorningSomeDaysBeforeTheDelivery() {
        OffsetDateTime due = GiftRules.reminderDue(LocalDate.of(2027, 3, 20), 7, ZoneId.of("Africa/Cairo"));
        assertThat(due.toLocalDate()).isEqualTo(LocalDate.of(2027, 3, 13));
        assertThat(due.toLocalTime()).isEqualTo(java.time.LocalTime.of(9, 0));
        assertThat(GiftRules.reminderDue(LocalDate.of(2027, 3, 20), 0, ZoneId.of("Africa/Cairo")).toLocalDate()).isEqualTo(LocalDate.of(2027, 3, 20));
    }
}
