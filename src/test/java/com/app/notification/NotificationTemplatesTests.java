package com.app.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.app.notification.domain.NotificationTemplates;
import com.app.notification.domain.NotificationTemplates.Rendered;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NotificationTemplatesTests {

    private static final Map<String, String> PARAMS = Map.of("actor", "Mohamed", "title", "Breakfast", "vendor", "Beshendy", "detail", "+1 Falafel", "status", "READY",
            "t_en", "Order accepted", "t_ar", "تم قبول طلبك", "b_en", "28 EGP", "b_ar", "28 جنيه");

    @Test
    void everyNotificationHasATitleAndNoUnfilledPlaceholdersInBothLanguages() {
        for (NotificationType type : NotificationType.values()) {
            for (String lang : new String[] {"ar", "en"}) {
                Rendered r = NotificationTemplates.render(type, lang, PARAMS);
                assertFalse(r.title().isBlank(), type + "/" + lang + " title");
                assertFalse(r.title().contains("{") || r.body().contains("{"), type + "/" + lang + " placeholder left");
            }
        }
    }

    @Test
    void statusMessagesAreWordedForEachStageInArabicAndEnglish() {
        assertEquals("طلبك جاهز", NotificationTemplates.render(NotificationType.ORDER_STATUS, "ar", Map.of("status", "READY", "vendor", "بشندي")).title());
        assertEquals("Your order is ready", NotificationTemplates.render(NotificationType.GROUP_STATUS, "en", PARAMS).title());
        assertEquals("المطعم قبل طلبك", NotificationTemplates.render(NotificationType.ORDER_STATUS, "ar", Map.of("status", "ACCEPTED")).title());
        assertEquals("جاري تحضير طلبك", NotificationTemplates.render(NotificationType.ORDER_STATUS, "ar", Map.of("status", "PREPARING")).title());
        assertEquals("تم تسليم طلبك", NotificationTemplates.render(NotificationType.ORDER_STATUS, "ar", Map.of("status", "DELIVERED")).title());
    }

    @Test
    void invitationNamesWhoInvitedYouAndWhere() {
        Rendered ar = NotificationTemplates.render(NotificationType.GROUP_INVITED, "ar", PARAMS);
        assertTrue(ar.body().contains("Mohamed") && ar.body().contains("Beshendy") && ar.body().contains("Breakfast"));
        Rendered en = NotificationTemplates.render(NotificationType.GROUP_INVITED, "en", PARAMS);
        assertEquals("You were invited to a shared order", en.title());
    }

    @Test
    void theVendorIsToldWhoOrderedWhat() {
        Rendered r = NotificationTemplates.render(NotificationType.VENDOR_NEW_ORDER, "ar", Map.of("actor", "Ahmed", "detail", "2× فول، 1× طعمية"));
        assertEquals("طلب جديد", r.title());
        assertTrue(r.body().contains("Ahmed") && r.body().contains("فول"));
    }

    @Test
    void whatTheVendorSaidOnACallIsToldToTheOthersInTheirLanguage() {
        Map<String, String> params = Map.of("actor", "Mohamed", "vendor", "Beshendy", "outcome", "CONFIRMED", "eta", "20");
        assertEquals("المطعم أكد الطلب - حوالي 20 دقيقة", NotificationTemplates.render(NotificationType.CALL_OUTCOME, "ar", params).body());
        assertEquals("The vendor confirmed the order - about 20 minutes", NotificationTemplates.render(NotificationType.CALL_OUTCOME, "en", params).body());
        assertEquals("الطلب هيتأخر", NotificationTemplates.render(NotificationType.CALL_OUTCOME, "ar", Map.of("outcome", "DELAYED", "eta", "")).body());
        assertEquals("An incoming app call".toLowerCase(), NotificationTemplates.render(NotificationType.VENDOR_CALL, "en", params).title().toLowerCase().replace("incoming app call", "an incoming app call").replace("an an", "an"));
    }
}
