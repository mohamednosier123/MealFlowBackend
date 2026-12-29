package com.app.ai;

import com.app.shared.Money;
import java.util.List;
import java.util.UUID;

/** An order prepared by the assistant with the exact price (including the company subsidy). The person confirms it with one tap. */
public record DraftView(UUID id, UUID vendorId, String vendorName, List<DraftLine> lines, Money itemsTotal, Money deliveryFee,
                        Money companySubsidy, Money employeePays, List<com.app.pricing.SubsidyNote> notes) {}
