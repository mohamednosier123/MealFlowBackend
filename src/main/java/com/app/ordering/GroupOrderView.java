package com.app.ordering;

import com.app.shared.Money;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * {@code consolidated} is what the vendor prepares (all people's items merged); {@code members} is the detail per person.
 * employeesPay + companySubsidy = itemsTotal + deliveryFee.
 */
public record GroupOrderView(UUID id, String title, String shareCode, UUID organizerId, String organizerName, UUID vendorId,
                             String vendorName, GroupOrderStatus status, boolean canAddItems, boolean canReduceItems,
                             Money deliveryFee, List<OrderLineView> consolidated, List<GroupMemberView> members, Money itemsTotal,
                             Money companySubsidy, Money employeesPay, Instant createdAt, Instant closesAt, Instant confirmedAt,
                             String paymentMode) {}
