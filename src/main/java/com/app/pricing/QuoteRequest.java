package com.app.pricing;

import com.app.shared.DomainException;
import java.time.ZonedDateTime;
import java.util.Currency;
import java.util.List;
import java.util.Objects;

/** One employee's lines (and their share of the delivery fee) at a given local time. */
public record QuoteRequest(
        Currency currency,
        String departmentId,
        ZonedDateTime at,
        List<QuoteLine> lines,
        com.app.shared.Money deliveryFee,
        EmployeeLimits limits,
        java.util.Map<String, ItemSubsidyFlag> itemFlags) {

    /** The shape every existing caller uses: no item carries a flag, so the company's policies decide. */
    public QuoteRequest(Currency currency, String departmentId, ZonedDateTime at, List<QuoteLine> lines,
                        com.app.shared.Money deliveryFee, EmployeeLimits limits) {
        this(currency, departmentId, at, lines, deliveryFee, limits, java.util.Map.of());
    }

    public QuoteRequest {
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(at, "at");
        if (lines == null || lines.isEmpty()) throw new DomainException("At least one line is required");
        lines = List.copyOf(lines);
        deliveryFee = deliveryFee == null ? com.app.shared.Money.zero(currency) : deliveryFee;
        limits = limits == null ? EmployeeLimits.none() : limits;
        itemFlags = itemFlags == null ? java.util.Map.of() : java.util.Map.copyOf(itemFlags);
        if (deliveryFee.isNegative()) throw new DomainException("Delivery fee cannot be negative");
        for (QuoteLine l : lines) {
            if (!l.total().currency().equals(currency)) throw new DomainException("Currency mismatch in line " + l.lineId());
        }
    }
}
