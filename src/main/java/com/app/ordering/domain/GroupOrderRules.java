package com.app.ordering.domain;

import com.app.ordering.GroupOrderStatus;
import com.app.ordering.OrderAction;
import com.app.ordering.OrderStatus;
import com.app.shared.DomainException;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who may do what, and until when. Items can be added until the kitchen has finished preparing (the vendor marks the
 * order READY); they can be reduced only until the vendor accepts, because after that the kitchen may already be cooking.
 */
public final class GroupOrderRules {

    private static final Set<GroupOrderStatus> ADD = EnumSet.of(GroupOrderStatus.OPEN, GroupOrderStatus.SUBMITTED, GroupOrderStatus.ACCEPTED, GroupOrderStatus.PREPARING);
    private static final Set<GroupOrderStatus> REDUCE = EnumSet.of(GroupOrderStatus.OPEN, GroupOrderStatus.SUBMITTED);
    private static final Set<GroupOrderStatus> ORGANIZER_CANCEL = EnumSet.of(GroupOrderStatus.OPEN, GroupOrderStatus.SUBMITTED);

    private GroupOrderRules() {}

    public static boolean canAddItems(GroupOrderStatus s) { return ADD.contains(s); }
    public static boolean canReduceItems(GroupOrderStatus s) { return REDUCE.contains(s); }
    public static boolean canJoin(GroupOrderStatus s) { return ADD.contains(s); }
    public static boolean canConfirm(GroupOrderStatus s) { return s == GroupOrderStatus.OPEN; }
    public static boolean canOrganizerCancel(GroupOrderStatus s) { return ORGANIZER_CANCEL.contains(s); }

    /** Rejecting or cancelling gives all the money back. */
    public static boolean releasesMoney(GroupOrderStatus next) {
        return next == GroupOrderStatus.REJECTED || next == GroupOrderStatus.CANCELLED;
    }

    /** Compares what a person had with what they now ask for, item by item, and refuses changes the status does not allow. */
    public static void checkEdit(GroupOrderStatus status, Map<UUID, Integer> current, Map<UUID, Integer> requested) {
        Set<UUID> items = new HashSet<>(current.keySet());
        items.addAll(requested.keySet());
        for (UUID item : items) {
            int delta = requested.getOrDefault(item, 0) - current.getOrDefault(item, 0);
            if (delta > 0 && !canAddItems(status)) {
                throw new DomainException("ORDER_LOCKED: the kitchen has finished, items can no longer be added");
            }
            if (delta < 0 && !canReduceItems(status)) {
                throw new DomainException("ORDER_LOCKED: the vendor already accepted the order, items can only be added now");
            }
        }
    }

    /** Vendor or administrator action on a confirmed order, using the same verified state machine as individual orders. */
    public static GroupOrderStatus staffTransition(GroupOrderStatus current, OrderAction action) {
        if (current == GroupOrderStatus.OPEN) throw new DomainException("The order has not been confirmed yet");
        OrderStatus next = OrderStateMachine.apply(OrderStatus.valueOf(current.name()), action, Actor.STAFF);
        return GroupOrderStatus.valueOf(next.name());
    }
}
