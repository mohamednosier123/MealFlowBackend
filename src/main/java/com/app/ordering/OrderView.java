package com.app.ordering;

import com.app.shared.Money;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderView(UUID id, UUID employeeId, String employeeName, UUID vendorId, String vendorName, OrderStatus status,
                        PaymentStatus paymentStatus, List<OrderLineView> lines, Money itemsTotal, Money deliveryFee,
                        Money companySubsidy, Money employeePays, String note, Instant createdAt,
                        java.math.BigDecimal deliveryLatitude, java.math.BigDecimal deliveryLongitude,
                        String deliveryLabel, String deliveryNote, Instant scheduledFor, Integer prepMinutes,
                        Instant cancellationCutoffAt, boolean canCancel, boolean canEdit, List<OrderHistoryView> history,
                        String paymentMode, String cancelRequestStatus,
                        /** What the restaurant said when it refused or called the order off: the employee reads it. */
                        String cancellationReason) {}
