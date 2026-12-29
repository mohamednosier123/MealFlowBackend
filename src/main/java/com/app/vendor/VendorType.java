package com.app.vendor;

/**
 * What a supplier sells. Only RESTAURANT and COFFEE_SHOP appear in the employee-facing list; a GIFT_SHOP is an occasion supplier
 * (see the gifts module) that the company buys from once or twice a year, not somewhere an employee orders lunch. MAINTENANCE is the
 * repair workshop the service coordinator assigns a fault to; it never appears in the food list.
 */
public enum VendorType { RESTAURANT, COFFEE_SHOP, GIFT_SHOP, MAINTENANCE }
