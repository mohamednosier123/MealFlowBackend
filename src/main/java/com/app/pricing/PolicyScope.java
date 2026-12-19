package com.app.pricing;

/** What a policy targets. When several policies match, the highest specificity wins. */
public enum PolicyScope {
    COMPANY(1), DEPARTMENT(2), SERVICE(3), CATEGORY(4), ITEM(5);

    private final int specificity;

    PolicyScope(int specificity) { this.specificity = specificity; }

    public int specificity() { return specificity; }
}
