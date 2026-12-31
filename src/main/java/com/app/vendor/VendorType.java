package com.app.vendor;

/**
 * What a supplier sells. Only RESTAURANT and COFFEE_SHOP appear in the employee-facing list; a GIFT_SHOP is an occasion supplier
 * (see the gifts module) that the company buys from once or twice a year, not somewhere an employee orders lunch. MAINTENANCE is the
 * repair workshop the service coordinator assigns a fault to; it never appears in the food list. SUPPLIES is the shop the
 * office buys its stock from — tea, sugar, paper, desk supplies — and it is never somewhere an employee orders lunch either.
 */
public enum VendorType { RESTAURANT, COFFEE_SHOP, GIFT_SHOP, MAINTENANCE, SUPPLIES }
