package com.app.ordering;

import java.util.List;
import java.util.UUID;

/** The client sends only ids and quantities. Prices, subsidy and totals are always computed by the backend. */
public record PlaceOrderCommand(UUID vendorId, List<OrderLineInput> lines, String note,
                                java.math.BigDecimal deliveryLatitude, java.math.BigDecimal deliveryLongitude,
                                String deliveryLabel, String deliveryNote, java.time.Instant scheduledFor,
                                String paymentMode) {
    /** An order with no destination of its own: it goes wherever the company pin says. */
    public PlaceOrderCommand(UUID vendorId, List<OrderLineInput> lines, String note) {
        this(vendorId, lines, note, null, null, null, null, null, null);
    }
}
