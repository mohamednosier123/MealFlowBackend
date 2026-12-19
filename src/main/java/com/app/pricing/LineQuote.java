package com.app.pricing;

import com.app.shared.Money;
import java.util.UUID;

public record LineQuote(String lineId, Money total, Money subsidy, Money employeePays, UUID policyId) {}
