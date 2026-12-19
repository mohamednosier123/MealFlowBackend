package com.app.ordering;

import java.util.List;
import java.util.UUID;

/** The client sends only ids and quantities. Prices, subsidy and totals are always computed by the backend. */
public record PlaceOrderCommand(UUID vendorId, List<OrderLineInput> lines, String note) {}
