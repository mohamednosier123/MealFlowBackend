package com.app.pricing;

public enum SubsidyKind {
    /** Company pays a fixed amount per order for the lines this policy wins (never more than those lines cost). */
    FIXED_AMOUNT,
    /** Company pays a percentage of each matching line. */
    PERCENTAGE,
    /** Company pays a percentage of the delivery fee. */
    DELIVERY_FEE_PERCENTAGE
}
