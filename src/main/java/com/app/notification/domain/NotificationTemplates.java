package com.app.notification.domain;

import com.app.notification.NotificationType;
import java.util.Map;

/** Wording of every notification in Arabic and English. Placeholders: {actor} {title} {vendor} {detail} {status}. */
public final class NotificationTemplates {

    public record Rendered(String title, String body) {}

    private NotificationTemplates() {}

    public static Rendered render(NotificationType type, String language, Map<String, String> params) {
        boolean ar = "ar".equalsIgnoreCase(language);
        String[] text = switch (type) {
            case GROUP_INVITED -> ar ? new String[] {"تمت دعوتك إلى طلب مشترك", "{actor} دعاك تنضم لطلب «{title}» من {vendor}"}
                    : new String[] {"You were invited to a shared order", "{actor} invited you to \"{title}\" at {vendor}"};
            case GROUP_JOINED -> ar ? new String[] {"{actor} انضم إلى الطلب", "«{title}»"} : new String[] {"{actor} joined the order", "\"{title}\""};
            case GROUP_ITEMS_CHANGED -> ar ? new String[] {"{actor} عدّل الطلب", "{detail}"} : new String[] {"{actor} updated the order", "{detail}"};
            case GROUP_CONFIRMED -> ar ? new String[] {"تم إرسال الطلب للمطعم", "{actor} أكد الطلب «{title}» من {vendor}"}
                    : new String[] {"The order was sent to the vendor", "{actor} confirmed \"{title}\" at {vendor}"};
            case GROUP_STATUS, ORDER_STATUS -> statusText(params.getOrDefault("status", ""), ar);
            case GROUP_NUDGE -> ar ? new String[] {"{actor} بيطلب منك تضيف أصنافك", "الطلب «{title}» من {vendor}"}
                    : new String[] {"{actor} asks you to add your items", "Order \"{title}\" at {vendor}"};
            case GROUP_MESSAGE -> ar ? new String[] {"{actor} في «{title}»", "{detail}"} : new String[] {"{actor} in \"{title}\"", "{detail}"};
            case VENDOR_NEW_ORDER -> ar ? new String[] {"طلب جديد", "{actor}: {detail}"} : new String[] {"New order", "{actor}: {detail}"};
            case VENDOR_ORDER_REMINDER -> ar ? new String[] {"طلب مستني ردك", "{actor}: الطلب ده مستني موافقتك من ٥ دقايق، وبعده هيتلغي تلقائي"}
                    : new String[] {"An order is waiting for your answer", "{actor}: this order has been waiting 5 minutes, and it is cancelled automatically after that"};
            case VENDOR_CALL -> ar ? new String[] {"مكالمة من التطبيق", "{actor} بيتصل بيك بخصوص طلب من {vendor}"}
                    : new String[] {"Incoming app call", "{actor} is calling you about an order from {vendor}"};
            case CALL_OUTCOME -> ar ? new String[] {"{actor} كلم المطعم", "{detail}"} : new String[] {"{actor} spoke with the vendor", "{detail}"};
            case VENDOR_ORDER_UPDATED -> ar ? new String[] {"تم تعديل طلب", "{actor} غيّر «{title}»: {detail}"}
                    : new String[] {"An order was updated", "{actor} changed \"{title}\": {detail}"};
            case OFFICE_UPDATE, MAINTENANCE_UPDATE, DELIVERY_ASSIGNED -> new String[] {"", ""};   // the office module already wrote the text in both languages (t_en, t_ar, b_en, b_ar)
            case LOW_STOCK -> ar ? new String[] {"المخزون قرب يخلص", "{title} · المتاح {detail}"}
                    : new String[] {"Low stock alert", "{title} · available {detail}"};
            case OFFICE_LOCATION_MISSING -> ar ? new String[] {"موقع المكتب مش متحدد", "تتبع المندوب مش هيشتغل غير لما تحدد موقع المكتب من الإعدادات"}
                    : new String[] {"Office location is not set", "Driver tracking stays empty until you set the office location in settings"};
        };
        // These three carry their own two-language text in the params, so the title and the body are read from there:
        // without DELIVERY_ASSIGNED in this line the driver got a row with an empty title and an empty body.
        if (type == NotificationType.OFFICE_UPDATE || type == NotificationType.MAINTENANCE_UPDATE
                || type == NotificationType.DELIVERY_ASSIGNED)
            return new Rendered(params.getOrDefault(ar ? "t_ar" : "t_en", ""), params.getOrDefault(ar ? "b_ar" : "b_en", ""));
        String body = text[1];
        if (type == NotificationType.CALL_OUTCOME) body = outcomeText(params.getOrDefault("outcome", ""), params.getOrDefault("eta", ""), ar);
        if (type == NotificationType.GROUP_STATUS || type == NotificationType.ORDER_STATUS) {
            // The body says what the order is and where it is going. When a caller knows only one of the two, the line
            // still says something: a notification is never a headline with an empty line under it.
            String title = params.getOrDefault("title", "").trim();
            String vendor = params.getOrDefault(ar ? "vendor" : "vendorEn", params.getOrDefault("vendor", "")).trim();
            if (!title.isEmpty() && !vendor.isEmpty()) body = ar ? "«" + title + "» من " + vendor : "\"" + title + "\" at " + vendor;
            else if (!title.isEmpty()) body = title;
            else if (!vendor.isEmpty()) body = ar ? "من " + vendor : "From " + vendor;
            else body = ar ? "طلبك في المكتب" : "Your office order";
            // Why it happened, when the caller knows: a refusal without a reason leaves the person guessing.
            String why = params.getOrDefault("detail", "").trim();
            if (!why.isEmpty()) body = body + " · " + why;
        }
        return new Rendered(fill(text[0], params, ar), fill(body, params, ar));
    }

    /** What the vendor told the caller, in words: "The vendor confirmed - about 20 minutes". */
    private static String outcomeText(String outcome, String eta, boolean ar) {
        String text = switch (outcome) {
            case "CONFIRMED" -> ar ? "المطعم أكد الطلب" : "The vendor confirmed the order";
            case "REFUSED" -> ar ? "المطعم مش قادر ينفذ الطلب" : "The vendor cannot make the order";
            case "DELAYED" -> ar ? "الطلب هيتأخر" : "The order will be late";
            case "CHANGED" -> ar ? "في صنف اتغير في الطلب" : "Something in the order was replaced";
            case "ON_THE_WAY" -> ar ? "الطلب في الطريق" : "The order is on the way";
            case "DELIVERED" -> ar ? "تم تسليم طلبك" : "Your order was delivered";
            default -> ar ? "تم التواصل مع المطعم" : "Spoke with the vendor";
        };
        return eta.isBlank() ? text : text + (ar ? " - حوالي " + eta + " دقيقة" : " - about " + eta + " minutes");
    }

    private static String[] statusText(String status, boolean ar) {
        String title = switch (status) {
            case "SUBMITTED" -> ar ? "تم إرسال الطلب" : "Order sent";
            case "ACCEPTED" -> ar ? "المطعم قبل طلبك" : "The vendor accepted your order";
            case "PREPARING" -> ar ? "جاري تحضير طلبك" : "Your order is being prepared";
            case "READY" -> ar ? "طلبك جاهز" : "Your order is ready";
            case "OUT_FOR_DELIVERY" -> ar ? "طلبك في الطريق إليك" : "Your order is on the way";
            case "DELIVERED" -> ar ? "تم تسليم طلبك" : "Your order was delivered";
            case "REJECTED" -> ar ? "المطعم رفض طلبك" : "The vendor rejected your order";
            case "CANCELLED" -> ar ? "تم إلغاء الطلب" : "The order was cancelled";
            // A shared order opens before it is sent: it says so instead of falling to the generic "an update".
            case "OPEN", "SHARED" -> ar ? "الطلب المشترك اتفتح" : "The shared order was opened";
            default -> ar ? "تحديث على طلبك" : "Order update";
        };
        return new String[] {title, ""};
    }

    /**
     * A value that has two languages travels twice - "vendor" and "vendorEn" - and the sentence takes the one it is
     * written in. Without it an Arabic notification read "من بشندي Beshendy": two names glued together inside one line.
     */
    private static String fill(String template, Map<String, String> params, boolean ar) {
        String out = template;
        for (String key : new String[] {"actor", "title", "vendor", "detail", "status"}) {
            String value = ar ? params.getOrDefault(key, "") : params.getOrDefault(key + "En", params.getOrDefault(key, ""));
            out = out.replace("{" + key + "}", value);
        }
        return out;
    }
}
