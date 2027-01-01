package com.app.ordering;

/** Separate from the order status on purpose: submitting an order never marks it paid. The payment module moves it forward. */
public enum PaymentStatus { UNPAID, PARTIALLY_PAID, PAID, REFUND_PENDING, REFUNDED, NONE }
