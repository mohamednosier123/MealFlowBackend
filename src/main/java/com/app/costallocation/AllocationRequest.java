package com.app.costallocation;

import com.app.shared.DomainException;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Complete, self-contained input of an allocation. Storing it next to the result makes every allocation
 * reproducible: running the engine again on the same request yields the same result, cent for cent.
 */
public record AllocationRequest(
        Currency currency,
        List<Participant> participants,
        SharedAmount discount,
        SharedAmount deliveryFee,
        List<SharedAmount> otherFees,
        SharedAmount companySubsidy) {

    public AllocationRequest {
        Objects.requireNonNull(currency, "currency");
        if (participants == null || participants.isEmpty()) throw new DomainException("At least one participant is required");
        participants = List.copyOf(participants);
        discount = discount == null ? SharedAmount.none(currency) : discount;
        deliveryFee = deliveryFee == null ? SharedAmount.none(currency) : deliveryFee;
        otherFees = otherFees == null ? List.of() : List.copyOf(otherFees);
        companySubsidy = companySubsidy == null ? SharedAmount.none(currency) : companySubsidy;

        Set<UUID> ids = new HashSet<>();
        for (Participant p : participants) {
            if (!ids.add(p.id())) throw new DomainException("Duplicate participant " + p.id());
            if (!p.itemsTotal().currency().equals(currency)) throw new DomainException("Currency mismatch for participant " + p.id());
        }
        List<SharedAmount> all = new java.util.ArrayList<>(otherFees);
        all.add(discount);
        all.add(deliveryFee);
        all.add(companySubsidy);
        for (SharedAmount s : all) {
            if (!s.amount().currency().equals(currency)) throw new DomainException("Currency mismatch in shared amount");
        }
    }
}
