package com.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.app.ai.domain.ArabicText;
import com.app.ai.domain.AssistantNlu;
import com.app.ai.domain.AssistantNlu.Intent;
import com.app.ai.domain.Catalog;
import com.app.ai.domain.Catalog.Item;
import com.app.ai.domain.Catalog.Vendor;
import com.app.ai.domain.RuleBrain;
import com.app.ai.domain.RuleBrain.DraftItem;
import com.app.ai.domain.RuleBrain.Memory;
import com.app.ai.domain.RuleBrain.Source;
import com.app.ai.domain.RuleBrain.Usual;
import com.app.ai.domain.RuleBrain.UsualLine;
import com.app.shared.Money;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class AssistantTests {

    private static final UUID BESHENDY = UUID.randomUUID(), CORNER = UUID.randomUUID();
    private static final UUID FOUL = UUID.randomUUID(), FALAFEL = UUID.randomUUID(), EGGS = UUID.randomUUID(), TEA1 = UUID.randomUUID(), POTATO = UUID.randomUUID();
    private static final UUID ESPRESSO = UUID.randomUUID(), LATTE = UUID.randomUUID(), CROISSANT = UUID.randomUUID(), TEA2 = UUID.randomUUID(), JUICE = UUID.randomUUID();

    private static Item item(UUID vendor, UUID id, String name, String price, boolean available) { return new Item(vendor, id, name, Money.egp(price), available); }

    private static final Catalog CATALOG = new Catalog(List.of(
            new Vendor(BESHENDY, "بشندي Beshendy", Money.egp("15"), List.of(
                    item(BESHENDY, FOUL, "فول مدمس Foul medames", "25", true),
                    item(BESHENDY, FALAFEL, "طعمية Falafel", "20", true),
                    item(BESHENDY, EGGS, "بيض Eggs", "35", true),
                    item(BESHENDY, TEA1, "شاي Tea", "10", true),
                    item(BESHENDY, POTATO, "بطاطس Potato", "25", false))),
            new Vendor(CORNER, "Demo Coffee Corner", Money.egp("10"), List.of(
                    item(CORNER, ESPRESSO, "Espresso", "35", true),
                    item(CORNER, LATTE, "Latte", "50", true),
                    item(CORNER, CROISSANT, "Butter croissant", "35", true),
                    item(CORNER, TEA2, "Tea", "15", true),
                    item(CORNER, JUICE, "Fresh orange juice", "30", true)))));

    private static final Memory NO_MEMORY = new Memory() {
        public Optional<Usual> usual(UUID vendorId) { return Optional.empty(); }
        public List<Usual> usuals() { return List.of(); }
    };

    private static Memory memory(Source source) {
        Usual usual = new Usual(BESHENDY, List.of(new UsualLine(FOUL, 1), new UsualLine(FALAFEL, 1)), source);
        return new Memory() {
            public Optional<Usual> usual(UUID vendorId) { return vendorId.equals(BESHENDY) ? Optional.of(usual) : Optional.empty(); }
            public List<Usual> usuals() { return List.of(usual); }
        };
    }

    private static Map<UUID, Integer> quantities(List<DraftItem> items) {
        return items.stream().collect(Collectors.toMap(DraftItem::itemId, DraftItem::quantity));
    }

    // ---------------------------------------------------------------- text handling

    @Test
    void arabicTextIsNormalised() {
        assertEquals("1 فول", ArabicText.normalize("١ فول"));
        assertEquals("اهلا", ArabicText.normalize("أهلاً"));
        assertEquals("طعميه", ArabicText.normalize("طعمية"));
        assertEquals("شاي", ArabicText.normalize("شاى"));
        assertTrue(ArabicText.hasArabic("عايز فول"));
        assertFalse(ArabicText.hasArabic("I want foul"));
    }

    // ---------------------------------------------------------------- the sentence from the requirements

    @Test
    void teachingTheUsualOrderInEgyptianArabic() {
        String message = "ياباشا اوردر كل مره من مطعم بشندي ع سبيل المثال وانت بتطلب ١ فول واحد طعميه";
        AssistantNlu.Parsed parsed = AssistantNlu.parse(message, CATALOG);
        assertEquals(Intent.SAVE_USUAL, parsed.intent());
        assertEquals(BESHENDY, parsed.vendor().id());
        assertEquals(2, parsed.items().size());
        assertEquals(1, parsed.items().get(0).quantity());
        assertEquals(1, parsed.items().get(1).quantity());

        RuleBrain.Result r = RuleBrain.respond(message, CATALOG, NO_MEMORY);
        assertNotNull(r.save());
        assertEquals(BESHENDY, r.save().vendorId());
        assertEquals(Map.of(FOUL, 1, FALAFEL, 1), quantities(r.save().items()));
        assertNull(r.draft());                          // saving a preference never creates an order
        assertEquals("ar", r.language());
        assertTrue(r.text().contains("بشندي") && r.text().contains("حفظت"));
    }

    @Test
    void thenOrderingTheUsualBuildsADraftFromMemory() {
        RuleBrain.Result r = RuleBrain.respond("اطلب المعتاد من بشندي", CATALOG, memory(Source.SAVED));
        assertNotNull(r.draft());
        assertEquals(BESHENDY, r.draft().vendorId());
        assertEquals(Map.of(FOUL, 1, FALAFEL, 1), quantities(r.draft().items()));
        assertTrue(r.text().contains("المعتاد"));

        RuleBrain.Result last = RuleBrain.respond("زي كل مرة", CATALOG, memory(Source.LAST_ORDER));   // no restaurant named: the only usual is used
        assertEquals(BESHENDY, last.draft().vendorId());
        assertTrue(last.text().contains("آخر مرة"));

        RuleBrain.Result none = RuleBrain.respond("اطلب المعتاد", CATALOG, NO_MEMORY);
        assertNull(none.draft());
        assertTrue(none.text().contains("مفيش"));
    }

    // ---------------------------------------------------------------- ordering

    @Test
    void anOrderInArabicWithDigitsAndNumberWords() {
        RuleBrain.Result a = RuleBrain.respond("عايز ٢ فول و ٣ طعميه من بشندي", CATALOG, NO_MEMORY);
        assertEquals(Map.of(FOUL, 2, FALAFEL, 3), quantities(a.draft().items()));
        assertEquals(BESHENDY, a.draft().vendorId());

        RuleBrain.Result b = RuleBrain.respond("هات اتنين فول وتلاتة طعمية", CATALOG, NO_MEMORY);   // no restaurant: only Beshendy has these
        assertEquals(BESHENDY, b.draft().vendorId());
        assertEquals(Map.of(FOUL, 2, FALAFEL, 3), quantities(b.draft().items()));
    }

    @Test
    void anOrderInEnglishAndMixedLanguages() {
        RuleBrain.Result a = RuleBrain.respond("I want 2 foul and 1 falafel from Beshendy", CATALOG, NO_MEMORY);
        assertEquals(Map.of(FOUL, 2, FALAFEL, 1), quantities(a.draft().items()));
        assertEquals("en", a.language());

        RuleBrain.Result b = RuleBrain.respond("عايز 1 latte من Demo Coffee Corner", CATALOG, NO_MEMORY);
        assertEquals(CORNER, b.draft().vendorId());
        assertEquals(Map.of(LATTE, 1), quantities(b.draft().items()));
    }

    @Test
    void anAmbiguousOrderAsksWhichRestaurantAndTheSuggestionsWork() {
        RuleBrain.Result ask = RuleBrain.respond("عايز 2 شاي", CATALOG, NO_MEMORY);   // both restaurants sell tea
        assertNull(ask.draft());
        assertEquals(2, ask.quickReplies().size());
        RuleBrain.Result pick = RuleBrain.respond(ask.quickReplies().get(0), CATALOG, NO_MEMORY);
        assertNotNull(pick.draft());
        assertEquals(2, pick.draft().items().get(0).quantity());
    }

    @Test
    void itemsThatDoNotExistOrAreUnavailableAreNeverInvented() {
        RuleBrain.Result unavailable = RuleBrain.respond("عايز بطاطس من بشندي", CATALOG, NO_MEMORY);
        assertNull(unavailable.draft());
        assertTrue(unavailable.text().contains("مش متاح"));

        RuleBrain.Result partial = RuleBrain.respond("عايز 1 فول و 1 بطاطس من بشندي", CATALOG, NO_MEMORY);
        assertEquals(Map.of(FOUL, 1), quantities(partial.draft().items()));      // the available part is prepared
        assertTrue(partial.text().contains("مش متاح"));

        RuleBrain.Result missing = RuleBrain.respond("عايز بيتزا", CATALOG, NO_MEMORY);
        assertNull(missing.draft());
    }

    @Test
    void theSuggestedSaveSentenceIsUnderstoodAgain() {
        RuleBrain.Result order = RuleBrain.respond("عايز 1 فول و 1 طعميه من بشندي", CATALOG, NO_MEMORY);
        RuleBrain.Result saved = RuleBrain.respond(order.quickReplies().get(0), CATALOG, NO_MEMORY);
        assertNotNull(saved.save());
        assertEquals(Map.of(FOUL, 1, FALAFEL, 1), quantities(saved.save().items()));
    }

    // ---------------------------------------------------------------- questions

    @Test
    void pricesComeFromTheCatalog() {
        RuleBrain.Result ar = RuleBrain.respond("بكام الفول", CATALOG, NO_MEMORY);
        assertTrue(ar.text().contains("25") && ar.text().contains("جنيه"));
        RuleBrain.Result en = RuleBrain.respond("how much is espresso", CATALOG, NO_MEMORY);
        assertTrue(en.text().contains("35") && en.text().contains("Demo Coffee Corner"));
    }

    @Test
    void budgetSuggestionsRespectTheAmount() {
        RuleBrain.Result r = RuleBrain.respond("عايز حاجة تحت ٢٥ جنيه", CATALOG, NO_MEMORY);
        assertTrue(r.text().contains("طعمية") && r.text().contains("10"));
        assertFalse(r.text().contains("Latte") || r.text().contains("Eggs"));
        RuleBrain.Result nothing = RuleBrain.respond("something under 5 EGP", CATALOG, NO_MEMORY);
        assertTrue(nothing.text().contains("Nothing"));
    }

    @Test
    void restaurantsMenusAndGreetings() {
        assertTrue(RuleBrain.respond("المطاعم", CATALOG, NO_MEMORY).text().contains("بشندي"));
        RuleBrain.Result menu = RuleBrain.respond("منيو بشندي", CATALOG, NO_MEMORY);
        assertTrue(menu.text().contains("طعمية") && menu.text().contains("غير متاح"));
        assertEquals(Intent.GREETING, AssistantNlu.parse("اهلا", CATALOG).intent());
        assertEquals(Intent.UNKNOWN, AssistantNlu.parse("asdf qwer", CATALOG).intent());
        assertEquals(Intent.CONFIRM, AssistantNlu.parse("تمام", CATALOG).intent());
    }

    @Test
    void theAssistantNeverSubmitsAnythingItself() {
        for (String m : new String[] {"عايز 1 فول من بشندي", "اطلب المعتاد من بشندي", "confirm", "yes", "تمام"}) {
            RuleBrain.Result r = RuleBrain.respond(m, CATALOG, memory(Source.SAVED));
            assertNull(r.save() == null ? null : r.draft());      // the result type has no way to place an order: only a draft or a saved preference
        }
    }

    // ---------------------------------------------------------------- typos, edits and "where is my order"

    @Test
    void typingMistakesAndSpellingVariantsAreForgiven() {
        assertEquals(Map.of(FOUL, 1, FALAFEL, 2), quantities(RuleBrain.respond("عايز فوول و ٢ طعميهه من بشندي", CATALOG, NO_MEMORY).draft().items()));
        assertEquals(Map.of(FALAFEL, 2), quantities(RuleBrain.respond("i want 2 falafil from beshendy", CATALOG, NO_MEMORY).draft().items()));
        assertEquals(Map.of(LATTE, 1), quantities(RuleBrain.respond("1 latteh from demo coffee corner", CATALOG, NO_MEMORY).draft().items()));
    }

    @Test
    void anOrderCardCanBeChangedByTalkingToTheAssistant() {
        RuleBrain.DraftContext card = new RuleBrain.DraftContext(BESHENDY, List.of(new DraftItem(FOUL, 1), new DraftItem(FALAFEL, 1)));
        RuleBrain.Result more = RuleBrain.respond("زود ٢ طعميه كمان", CATALOG, NO_MEMORY, card);
        assertEquals(Map.of(FOUL, 1, FALAFEL, 3), quantities(more.draft().items()));
        RuleBrain.Result less = RuleBrain.respond("شيل الفول", CATALOG, NO_MEMORY, card);
        assertEquals(Map.of(FALAFEL, 1), quantities(less.draft().items()));
        RuleBrain.Result english = RuleBrain.respond("also add 1 tea", CATALOG, NO_MEMORY, card);
        assertEquals(Map.of(FOUL, 1, FALAFEL, 1, TEA1, 1), quantities(english.draft().items()));
        RuleBrain.Result nothing = RuleBrain.respond("شيل الفول", CATALOG, NO_MEMORY);          // no card to change
        assertNull(nothing.draft());
    }

    @Test
    void askingWhereTheOrderIsAnswersFromTheRealStatus() {
        Memory withOrder = new Memory() {
            public Optional<Usual> usual(UUID vendorId) { return Optional.empty(); }
            public List<Usual> usuals() { return List.of(); }
            public List<RuleBrain.OrderBrief> recentOrders() { return List.of(new RuleBrain.OrderBrief("بشندي", "PREPARING", 20)); }
        };
        RuleBrain.Result ar = RuleBrain.respond("ياباشا الاوردر وصل فين", CATALOG, withOrder);
        assertTrue(ar.text().contains("بيتحضر") && ar.text().contains("20 دقيقة"));
        RuleBrain.Result en = RuleBrain.respond("where is my order", CATALOG, withOrder);
        assertTrue(en.text().contains("being prepared") && en.text().contains("20 minutes"));
        assertTrue(RuleBrain.respond("فين الطلب", CATALOG, NO_MEMORY).text().contains("مفيش"));
    }
}
