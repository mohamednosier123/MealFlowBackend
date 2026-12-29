package com.app.ordering;

import com.app.shared.Money;
import java.util.List;
import java.util.UUID;

/** Exactly what placing the same order right now would charge. Nothing is saved or posted. */
public record OrderQuoteView(UUID vendorId, String vendorName, List<OrderLineView> lines, Money itemsTotal, Money deliveryFee,
                             Money deliverySubsidy, Money companySubsidy, Money employeePays, List<com.app.pricing.SubsidyNote> notes) {}
