package com.app.shared.web;

import com.app.shared.Money;

/** API representation of money: amounts are strings so no client ever has to parse a float. */
public record MoneyDto(String amount, String currency) {
    public static MoneyDto of(Money m) { return m == null ? null : new MoneyDto(m.amount().toPlainString(), m.currency().getCurrencyCode()); }
}
