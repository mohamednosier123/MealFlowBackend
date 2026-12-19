package com.app.costallocation;

import com.app.shared.Money;
import java.util.List;

/**
 * Invariant (checked by the engine): employeeContributions + companyContribution = orderTotal, where
 * orderTotal = sum(items) - discount + delivery + fees.
 */
public record AllocationResult(
        AllocationRequest request,
        List<ParticipantAllocation> lines,
        Money orderTotal,
        Money companyContribution,
        Money employeeContributions) {

    public AllocationResult { lines = List.copyOf(lines); }

    /** The same allocation with every amount negated: used for full cancellations and refunds (reversing ledger postings). */
    public AllocationResult negated() {
        return new AllocationResult(request, lines.stream().map(ParticipantAllocation::negated).toList(),
                orderTotal.negate(), companyContribution.negate(), employeeContributions.negate());
    }
}
