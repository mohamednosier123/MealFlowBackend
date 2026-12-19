package com.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.app.ai.domain.CallAnalysis;
import com.app.ai.domain.CallAnalysis.Outcome;
import org.junit.jupiter.api.Test;

class CallAnalysisTests {

    private static CallAnalysis.Result a(String note) { return CallAnalysis.analyze(note); }

    @Test
    void confirmationWithATimeInEgyptianArabic() {
        assertEquals(new CallAnalysis.Result(Outcome.CONFIRMED, 20), a("كلمتهم قالوا تمام الأوردر هيوصل بعد ٢٠ دقيقة"));
        assertEquals(new CallAnalysis.Result(Outcome.CONFIRMED, 15), a("قالي هيوصل في ربع ساعة"));
        assertEquals(new CallAnalysis.Result(Outcome.CONFIRMED, 30), a("نص ساعة وهيكون عندك"));
        assertEquals(new CallAnalysis.Result(Outcome.CONFIRMED, 10), a("اتأكدوا من الطلب وعشر دقايق"));
        assertEquals(120, a("قال ساعتين").etaMinutes());
        assertEquals(90, a("ساعة ونص").etaMinutes());
    }

    @Test
    void refusalDelayAndChanges() {
        assertEquals(Outcome.REFUSED, a("قالوا الفول خلص ومفيش").outcome());
        assertEquals(Outcome.REFUSED, a("they said they are closed").outcome());
        assertEquals(Outcome.DELAYED, a("هيتأخر شوية بسبب الزحمة").outcome());
        assertEquals(Outcome.CHANGED, a("هيبعتوا بطاطس بدل الطعمية").outcome());
        assertEquals(Outcome.CHANGED, a("they will send tea instead of juice").outcome());
    }

    @Test
    void onTheWayAndDelivered() {
        assertEquals(Outcome.ON_THE_WAY, a("الأوردر خرج وفي الطريق").outcome());
        assertEquals(Outcome.ON_THE_WAY, a("the driver is on the way").outcome());
        assertEquals(Outcome.DELIVERED, a("الأوردر وصل واستلمته").outcome());
        assertEquals(Outcome.DELIVERED, a("it arrived").outcome());
    }

    @Test
    void englishConfirmationAndNoProblemIsGoodNews() {
        assertEquals(new CallAnalysis.Result(Outcome.CONFIRMED, 25), a("They confirmed the order, about 25 minutes"));
        assertEquals(Outcome.CONFIRMED, a("مفيش مشكلة هيجهزوه").outcome());
        assertEquals(1 * 60, a("it will take one hour").etaMinutes());
    }

    @Test
    void unclearNotesAreNotGuessed() {
        assertEquals(Outcome.UNKNOWN, a("كلمتهم").outcome());
        assertNull(a("").etaMinutes());
        assertEquals(Outcome.UNKNOWN, a(null).outcome());
    }
}
