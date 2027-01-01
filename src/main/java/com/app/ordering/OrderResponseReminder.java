package com.app.ordering;

import java.util.UUID;

/**
 * An order has been waiting for the restaurant's answer longer than it should. The restaurant is reminded once, before the
 * order is taken away: a kitchen that is busy still has a chance to say yes.
 */
public record OrderResponseReminder(UUID tenantId, UUID orderId) {}
