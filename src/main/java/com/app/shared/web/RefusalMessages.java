package com.app.shared.web;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The sentences a refusal can be read in.
 *
 * <p>A refusal carries a code of its own (see {@link ApiExceptionHandler}); this is the text behind each code, in both
 * languages, served at {@code /api/v1/i18n/messages} so a client can translate a refusal it has never seen before. The
 * app also carries its own copy, because a phone that cannot reach the server still has to explain why it cannot reach
 * the server; this endpoint is what keeps a new code from arriving as a bare word on a screen that has not shipped yet.
 */
public final class RefusalMessages {

    private RefusalMessages() {}

    /** code -> {English, Arabic}. */
    private static final Map<String, String[]> MESSAGES = new LinkedHashMap<>();

    static {
        put("BAD_REQUEST", "The request was not accepted. Check the details and try again.",
                "الطلب ما اترفضش لسبب واضح. راجع البيانات وجرّب تاني.");
        put("VALIDATION_FAILED", "Some of the details are missing or not right.",
                "فيه بيانات ناقصة أو مش صح.");
        put("REQUIRED", "A required field is empty.", "فيه خانة مطلوبة فاضية.");
        put("LENGTH", "One of the fields is too long or too short.", "فيه خانة طويلة أو قصيرة أكتر من اللازم.");
        put("RANGE", "One of the numbers is out of the allowed range.", "فيه رقم برّه المدى المسموح.");
        put("EMAIL", "That is not a valid email address.", "الإيميل ده مش صحيح.");
        put("FORMAT", "One of the fields is in the wrong form.", "فيه خانة شكلها مش صح.");
        put("DATE", "That date is not allowed.", "التاريخ ده مش مسموح.");
        put("INVALID", "One of the fields is not valid.", "فيه خانة مش صحيحة.");
        put("FORBIDDEN", "Your role is not allowed to do this.", "مالكش صلاحية للإجراء ده.");
        put("AUTHENTICATION_REQUIRED", "Your session ended. Sign in again.", "الجلسة خلصت. سجّل دخول تاني.");
        put("UNAUTHORIZED", "Your session ended. Sign in again.", "الجلسة خلصت. سجّل دخول تاني.");
        put("NOT_FOUND", "Not found.", "غير موجود.");
        put("CONFLICT", "Someone else changed this at the same time. Reload and try again.",
                "حد تاني عدّل الحاجة دي في نفس الوقت. حدّث الصفحة وجرّب تاني.");
        put("REFUSED", "That is not possible right now. Try again, or ask an administrator.",
                "مش ممكن دلوقتي. جرّب تاني أو كلّم المسؤول.");
        put("OFFICE_STAFF_ONLY", "This is for the office staff only.", "الحاجة دي للأوفيس بوي والأدمن بس.");
        put("NO_EMPLOYEE_PROFILE", "This account is not linked to an employee record.",
                "الحساب ده مش مربوط بموظف.");
        put("ORDER_NOT_FOUND", "This order is not there.", "الطلب ده مش موجود.");
        put("VENDOR_NOT_FOUND", "This supplier is not there.", "المورد ده مش موجود.");
        put("MAINTENANCE_REQUEST_NOT_FOUND", "This maintenance request is not there.", "طلب الصيانة ده مش موجود.");
        put("UNKNOWN_ACTION", "That action is not one this order knows.", "الحركة دي مش معروفة للطلب ده.");
        put("ORDER_NOT_EDITABLE", "The kitchen has started preparing it, so the order cannot be changed.",
                "المطبخ بدأ يحضّر، فمش ممكن تعديل الطلب.");
        put("ORDER_CUTOFF_PASSED", "The time for changing or cancelling this order has passed.",
                "وقت تعديل أو إلغاء الطلب عدّى.");
        put("ORDER_ALREADY_CANCELLED", "This order was cancelled.", "الطلب ده اتلغى.");
        put("ORDER_ALREADY_REJECTED", "The restaurant rejected this order.", "المطعم رفض الطلب ده.");
        put("ORDER_ALREADY_DELIVERED", "This order was already delivered.", "الطلب ده اتسلّم خلاص.");
        put("ORDER_NOT_CANCELLABLE", "This order can no longer be cancelled.", "الطلب ده مش ممكن يتلغى خلاص.");
        put("ITEM_UNAVAILABLE", "One of the items is not available right now.", "فيه صنف مش متاح دلوقتي.");
        put("VENDOR_INACTIVE", "This place is not taking orders.", "المكان ده مش بياخد طلبات دلوقتي.");
        put("NOT_WEEK_CASH", "This booking is not cash-after-a-week, so there is nothing to collect.",
                "الحجز ده مش كاش آخر الأسبوع، فمفيش حاجة تتحصّل.");
        put("INVALID_TRANSITION", "This action is not possible while the request is in its current state.",
                "الحركة دي مش ممكنة والحاجة في حالتها الحالية.");
        put("NOT_ALLOWED", "You are not the person this belongs to.", "الحاجة دي مش بتاعتك.");
        put("PAYMENT_EXCEEDS_OUTSTANDING", "The amount is more than what is owed.", "المبلغ أكتر من المستحق.");
        put("AMOUNT_DECIMALS_INVALID", "Money is pounds and piastres: two decimals at most.",
                "الفلوس جنيه وقروش: منزلتين عشريتين بالكتير.");
        put("PRICE_INVALID", "The price has to be more than zero.", "السعر لازم يكون أكتر من صفر.");
        put("NO_APPROVED_PRICE", "There is no approved price on this yet.", "مفيش سعر متوافق عليه لسه.");
        put("NO_QUOTATION", "There is no price on this request yet.", "مفيش سعر على الطلب ده لسه.");
        put("QUOTATION_OUTDATED", "That price is no longer on offer. Pick one of the live prices.",
                "السعر ده مش قايم خلاص. اختار واحد من الأسعار الحالية.");
        put("CANNOT_DEACTIVATE_YOURSELF", "You cannot deactivate your own account.", "مش ممكن توقف حسابك انت.");
        put("CREDIT_WEEK_UNSETTLED", "An earlier cash week is still open. Close it first.",
                "فيه أسبوع كاش قديم لسه مفتوح. اقفله الأول.");
        put("CASH_IN_A_WEEK_UNSETTLED", "An earlier cash week is still open. Close it first.",
                "فيه أسبوع كاش قديم لسه مفتوح. اقفله الأول.");
        put("ALREADY_COLLECTED", "The cash for this one was already collected.", "الكاش بتاع ده اتخصّل خلاص.");
        put("ALREADY_CONFIRMED", "This was already confirmed.", "ده اتأكد خلاص.");
        put("PAYMENT_METHOD_INVALID", "That way of paying is not one this screen offers.",
                "طريقة الدفع دي مش متاحة في الشاشة دي.");
        put("CATERING_ALREADY_PAID", "This event was already paid, so it needs a manual adjustment from finance.",
                "المناسبة دي اتدفعت خلاص، فمحتاجة تسوية يدوية من المالية.");
        put("CATERING_NOT_OPEN_FOR_OFFERS", "The event is not open for offers any more.",
                "المناسبة مبقتش مفتوحة للعروض.");
        put("CASH_TAKEN_BY_RESTAURANT", "The restaurant confirms the cash for this order.",
                "المطعم هو اللي بيأكد استلام كاش الطلب ده.");
        put("POLL_ALREADY_OPEN", "You already have an open poll. Wait for it to end, or ask an administrator to close it.",
                "عندك استطلاع مفتوح. استنى لما يخلص، أو اطلب من الأدمن يقفله.");
        put("POLL_CLOSED", "Voting is closed on this poll.", "التصويت على الاستطلاع ده مقفول.");
        put("RESERVATION_NOT_DELIVERABLE", "This booking is not in a state that can be handed over.",
                "الحجز ده مش في حالة تسمح بتسليمه.");
        put("NOT_DELIVERED", "The meal has not been handed over yet.", "الأكل ما اتسلّمش لسه.");
        put("DELIVERY_NOT_AVAILABLE", "There is no driver free for this order right now.",
                "مفيش مندوب متاح للطلب ده دلوقتي.");
        put("DELIVERY_NOT_FOUND", "This delivery is not there.", "التوصيلة دي مش موجودة.");
        put("CATERING_NO_SELECTED_OFFER", "Choose an offer before approving the event.",
                "اختار عرض قبل ما تعتمد المناسبة.");
        put("CATERING_NOT_APPROVED", "The event is not approved yet.", "المناسبة لسه ما اتعتمدتش.");
        put("CATERING_ALREADY_RECEIVED", "The event was already received.", "المناسبة اتستلمت خلاص.");
        put("NO_CANCEL_REQUEST", "There is no cancellation request on this order.",
                "مفيش طلب إلغاء على الطلب ده.");
        put("ALREADY_PAID", "This was already paid.", "ده اتدفع خلاص.");
        put("NOTHING_TO_REFUND", "Nothing was charged on this, so there is nothing to refund.",
                "مفيش خصم على ده، فمفيش حاجة تترد.");
        put("PAYMENT_INVALID", "That payment is not valid for this order.", "الدفعة دي مش صحيحة للطلب ده.");
        put("ALREADY_DELIVERED", "This was already delivered.", "ده اتسلّم خلاص.");
        put("SETTLEMENT_KIND_INVALID", "That is not a kind of settlement.", "نوع التسوية ده مش موجود.");
        put("STATUS_INVALID", "That is not a state a contract can be in.", "الحالة دي مش حالة ياخدها العقد.");
        put("NOTHING_TO_CHANGE", "The request did not ask to change anything.", "الطلب مفيهوش أي تغيير.");
        put("ALREADY_ENDED", "This contract was ended already.", "العقد ده اتقفل خلاص.");
        put("ALREADY_PAID", "This invoice was paid already.", "الفاتورة دي متدفعة خلاص.");
        put("SETTLEMENT_NET_NEGATIVE", "The supplier already took more cash than it sold in this period.",
                "المورد خد كاش أكتر من قيمة اللي باعه في الفترة دي.");
        put("SETTLEMENT_KIND_AUTOMATIC", "A gift campaign and a catered event are billed from their own screens, not by hand.",
                "حملة الهدايا والمناسبات بتتسجل من شاشتها، مش بإيد.");
        put("SETTLEMENT_KIND_NO_SOURCE", "Nothing is recorded for this kind yet, so there is nothing to settle.",
                "مفيش حاجة مسجّلة من النوع ده لسه، فمفيش حاجة تتسوّى.");
        put("SETTLEMENT_NOTHING_TO_SETTLE", "There is nothing unsettled for this supplier in this period.",
                "مفيش حاجة مستحقة للمورد ده في الفترة دي.");
        put("SUPPLIER_REQUIRED", "Choose the supplier this was bought from.", "اختار المورد اللي اتشرى منه.");
        put("SUPPLIES_VENDOR_REQUIRED", "This supplier does not sell office stock.", "المورد ده مش بيبيع مستلزمات مكتب.");
        put("SUPPLIES_SUPPLIER_REQUIRED", "This account does not manage a supplier of office stock.",
                "الحساب ده مش مسؤول عن مورد مستلزمات.");
        put("SUPPLIES_PURCHASE_IN_FUTURE", "A purchase cannot be dated in the future.", "مينفعش تسجّل شراء بتاريخ لسه مجاش.");
        put("SUPPLIES_PURCHASE_NOT_FOUND", "This purchase is not there.", "الشراء ده مش موجود.");
        put("SERVER_ERROR", "The server is not answering. Try again in a minute.",
                "السيرفر مش بيرد دلوقتي. جرّب تاني بعد شوية.");
    }

    private static void put(String code, String english, String arabic) {
        MESSAGES.put(code, new String[] {english, arabic});
    }

    /** Every sentence this build knows, in the language asked for. Arabic is the default: it is what this product speaks. */
    public static Map<String, String> all(String language) {
        boolean ar = !"en".equalsIgnoreCase(language);
        Map<String, String> out = new LinkedHashMap<>();
        MESSAGES.forEach((code, text) -> out.put(code, text[ar ? 1 : 0]));
        return out;
    }

    /** The sentence for one code, or null when this build has no words for it. */
    public static String of(String code, String language) {
        String[] text = MESSAGES.get(code);
        if (text == null) return null;
        return text[!"en".equalsIgnoreCase(language) ? 1 : 0];
    }
}
