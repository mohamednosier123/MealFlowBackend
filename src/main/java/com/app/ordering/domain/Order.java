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
                    String deliveryLabel, String deliveryNote, Instant scheduledFor, Integer prepMinutes) {

    public Order withStatus(OrderStatus next) {
        Instant delivered = next == OrderStatus.DELIVERED ? (deliveredAt == null ? Instant.now() : deliveredAt) : deliveredAt;
        return new Order(id, tenantId, employeeId, vendorId, vendorName, next, paymentStatus, lines, itemsTotal, deliveryFee,
                companySubsidy, employeePays, note, idempotencyKey, ledgerTransactionId, createdAt, delivered,
                deliveryLatitude, deliveryLongitude, deliveryLabel, deliveryNote, scheduledFor, prepMinutes);
    }

    /** The same order with a different payment state: a paid order that was cancelled waits for its refund. */
    public Order withPaymentStatus(PaymentStatus next) {
        return new Order(id, tenantId, employeeId, vendorId, vendorName, status, next, lines, itemsTotal, deliveryFee,
                companySubsidy, employeePays, note, idempotencyKey, ledgerTransactionId, createdAt, deliveredAt,
                deliveryLatitude, deliveryLongitude, deliveryLabel, deliveryNote, scheduledFor, prepMinutes);
    }

    /** The moment the employee can no longer cancel or change this order. */
    public Instant cancellationCutoff() {
        int prep = prepMinutes == null || prepMinutes <= 0 ? 30 : prepMinutes;
        java.time.Duration d = java.time.Duration.ofMinutes(prep);
        return scheduledFor != null ? scheduledFor.minus(d) : createdAt.plus(d);
    }

    /** Before the cutoff and not yet in the kitchen's hands for good: SUBMITTED, ACCEPTED or PREPARING. */
    public boolean canChange(Instant now) {
        boolean open = status == OrderStatus.SUBMITTED || status == OrderStatus.ACCEPTED || status == OrderStatus.PREPARING;
        return open && now.isBefore(cancellationCutoff());
    }
}
