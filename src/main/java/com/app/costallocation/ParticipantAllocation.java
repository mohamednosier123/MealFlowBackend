package com.app.costallocation;

import com.app.shared.Money;
import java.util.UUID;

/** The exact breakdown one employee sees. subtotal = items - discount + delivery + fees; employeePays = subtotal - companySubsidy. */
public record ParticipantAllocation(
        UUID participantId,
        Money itemsTotal,
        Money discount,
        Money delivery,
        Money fees,
        Money subtotal,
        Money companySubsidy,
        Money employeePays) {

    public ParticipantAllocation negated() {
        return new ParticipantAllocation(participantId, itemsTotal.negate(), discount.negate(), delivery.negate(),
                fees.negate(), subtotal.negate(), companySubsidy.negate(), employeePays.negate());
    }
}
