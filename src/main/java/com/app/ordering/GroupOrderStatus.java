package com.app.ordering;

/** OPEN = people are still choosing and nothing has been charged. From SUBMITTED on, the names match OrderStatus. */
public enum GroupOrderStatus { OPEN, SUBMITTED, ACCEPTED, PREPARING, READY, DELIVERED, REJECTED, CANCELLED }
