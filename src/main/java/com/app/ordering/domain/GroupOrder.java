package com.app.ordering.domain;

import com.app.ordering.GroupOrderStatus;
import com.app.shared.Money;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record GroupOrder(UUID id, UUID tenantId, UUID organizerId, UUID vendorId, String vendorName, String title, String shareCode,
                         GroupOrderStatus status, Money deliveryFee, int chargeVersion, UUID ledgerTransactionId, Instant createdAt, Instant closesAt,
                         Instant confirmedAt, UUID confirmedBy, List<Member> members, List<Line> lines, List<Share> shares) {

    public record Member(UUID employeeId, Instant joinedAt) {}

    public record Line(UUID employeeId, UUID itemId, UUID categoryId, String name, Money unitPrice, int quantity) {}

    public record Share(UUID employeeId, Money itemsTotal, Money delivery, Money companySubsidy, Money employeePays) {}

    public GroupOrder {
        members = List.copyOf(members);
        lines = List.copyOf(lines);
        shares = List.copyOf(shares);
    }

    public boolean isMember(UUID employeeId) { return members.stream().anyMatch(m -> m.employeeId().equals(employeeId)); }

    public Map<UUID, Integer> quantitiesOf(UUID employeeId) {
        Map<UUID, Integer> q = new HashMap<>();
        for (Line l : lines) if (l.employeeId().equals(employeeId)) q.put(l.itemId(), l.quantity());
        return q;
    }

    public int totalQuantity() { return lines.stream().mapToInt(Line::quantity).sum(); }

    public GroupOrder withStatus(GroupOrderStatus s) {
        return new GroupOrder(id, tenantId, organizerId, vendorId, vendorName, title, shareCode, s, deliveryFee, chargeVersion,
                ledgerTransactionId, createdAt, closesAt, confirmedAt, confirmedBy, members, lines, shares);
    }

    public GroupOrder withMembers(List<Member> m) {
        return new GroupOrder(id, tenantId, organizerId, vendorId, vendorName, title, shareCode, status, deliveryFee, chargeVersion,
                ledgerTransactionId, createdAt, closesAt, confirmedAt, confirmedBy, m, lines, shares);
    }

    public GroupOrder withLines(List<Line> l) {
        return new GroupOrder(id, tenantId, organizerId, vendorId, vendorName, title, shareCode, status, deliveryFee, chargeVersion,
                ledgerTransactionId, createdAt, closesAt, confirmedAt, confirmedBy, members, l, shares);
    }

    public GroupOrder withShares(List<Share> s) {
        return new GroupOrder(id, tenantId, organizerId, vendorId, vendorName, title, shareCode, status, deliveryFee, chargeVersion,
                ledgerTransactionId, createdAt, closesAt, confirmedAt, confirmedBy, members, lines, s);
    }

    public GroupOrder withCharge(int version, UUID transactionId) {
        return new GroupOrder(id, tenantId, organizerId, vendorId, vendorName, title, shareCode, status, deliveryFee, version,
                transactionId, createdAt, closesAt, confirmedAt, confirmedBy, members, lines, shares);
    }

    public GroupOrder confirmed(Instant at, UUID by) {
        return new GroupOrder(id, tenantId, organizerId, vendorId, vendorName, title, shareCode, GroupOrderStatus.SUBMITTED, deliveryFee,
                chargeVersion, ledgerTransactionId, createdAt, closesAt, at, by, members, lines, shares);
    }
}
