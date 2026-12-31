package com.app.ordering;

import com.app.shared.Money;
import java.util.List;
import java.util.UUID;

/** One person's part of a shared order: what they asked for and exactly what they pay. */
public record GroupMemberView(UUID employeeId, String employeeName, List<OrderLineView> lines, Money itemsTotal, Money deliveryShare,
                              Money companySubsidy, Money employeePays, Money allowanceApplied, Money amountDueToOwner,
                              java.time.Instant paidToOwnerAt, Money paidToOwnerAmount) {}
