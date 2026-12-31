package com.app.ordering;

import java.time.Instant;
import java.util.UUID;

/** One step of an order's life: what it became, when, who moved it and why. */
public record OrderHistoryView(Instant at, OrderStatus status, String by, String reason) {}
