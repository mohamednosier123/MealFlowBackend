package com.app.pricing;

import com.app.shared.DomainException;
import com.app.shared.Money;
import java.util.Objects;

public record QuoteLine(String lineId, ServiceType serviceType, String itemId, String categoryId, String serviceId, Money total) {
    public QuoteLine {
        Objects.requireNonNull(lineId, "lineId");
        Objects.requireNonNull(serviceType, "serviceType");
        Objects.requireNonNull(total, "total");
        if (total.isNegative()) throw new DomainException("Line total cannot be negative");
    }
}
