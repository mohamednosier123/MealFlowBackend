package com.app.ordering.domain;

import com.app.ordering.OrderLineView;
import com.app.ordering.OrderStatus;
import com.app.ordering.PaymentStatus;
import com.app.shared.Money;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Order(UUID id, UUID tenantId, UUID employeeId, UUID vendorId, String vendorName, OrderStatus status,
                    PaymentStatus paymentStatus, List<OrderLineView> lines, Money itemsTotal, Money deliveryFee,
                    Money companySubsidy, Money employeePays, String note, String idempotencyKey, UUID ledgerTransactionId,
                    Instant createdAt, Instant deliveredAt,
                    java.math.BigDecimal deliveryLatitude, java.math.BigDecimal deliveryLongitude,
                    String deliveryLabel, String deliveryNote, Instant scheduledFor) {

    public Order withStatus(OrderStatus next) {
        Instant delivered = next == OrderStatus.DELIVERED ? (deliveredAt == null ? Instant.now() : deliveredAt) : deliveredAt;
        return new Order(id, tenantId, employeeId, vendorId, vendorName, next, paymentStatus, lines, itemsTotal, deliveryFee,
                companySubsidy, employeePays, note, idempotencyKey, ledgerTransactionId, createdAt, delivered,
                deliveryLatitude, deliveryLongitude, deliveryLabel, deliveryNote, scheduledFor);
    }
}
