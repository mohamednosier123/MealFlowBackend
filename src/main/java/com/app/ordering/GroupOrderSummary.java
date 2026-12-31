package com.app.ordering;

import com.app.shared.Money;
import java.time.Instant;
import java.util.UUID;

public record GroupOrderSummary(UUID id, String title, String vendorName, GroupOrderStatus status, String organizerName,
                                int memberCount, int itemCount, Money myPays, Instant createdAt, Instant closesAt,
                                Money itemsTotal, Money companySubsidy, Money employeesPay) {}
