/**
 * Gifts and occasions: one campaign per occasion (Ramadan, Eid, Sham El-Nessim, a birthday) with one item, a quantity, a delivery
 * date and a list of people who receive it. One supplier quotes, the administrator approves that exact quote, the office boy receives
 * the goods and records who got what, and the platform's margin comes off the supplier side through the existing vendor settlement.
 * It depends on company, identity, audit, vendor and payment, and tells people what happened through GiftNotification.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Gifts & Occasions", allowedDependencies = {"company", "identity", "audit", "vendor", "payment", "shared"})
package com.app.gifts;
