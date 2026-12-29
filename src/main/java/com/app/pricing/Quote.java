package com.app.pricing;

import com.app.shared.Money;
import java.util.List;

/** Exact calculation shown to the employee. employeePays = itemsTotal + deliveryFee - totalSubsidy. */
public record Quote(
        List<LineQuote> lines,
        Money itemsTotal,
        Money deliveryFee,
        Money deliverySubsidy,
        Money totalSubsidy,
        Money employeePays,
        List<SubsidyNote> notes) {}
