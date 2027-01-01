package com.app.ledger;

import java.math.BigDecimal;

/**
 * What one person still owes, split by the thing they owe it for. The four add up to the amount itself, always: the
 * wallet and the unified report read this one answer, so the two screens can never tell different stories.
 */
public record OwedBreakdown(BigDecimal orders, BigDecimal buffet, BigDecimal group, BigDecimal other) {

    public BigDecimal total() {
        return orders.add(buffet).add(group).add(other);
    }
}
