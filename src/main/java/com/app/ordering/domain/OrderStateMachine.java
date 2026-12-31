package com.app.ordering.domain;

import com.app.ordering.OrderAction;
import com.app.ordering.OrderStatus;
import com.app.shared.DomainException;
import java.util.Set;

/**
 * SUBMITTED -> ACCEPTED -> PREPARING -> READY -> DELIVERED, with REJECTED (vendor) and CANCELLED as exits.
 * Employees may cancel only before the vendor accepts. Staff (vendor manager, administrator) may cancel until PREPARING ends.
 */
public final class OrderStateMachine {

    private OrderStateMachine() {}

    public static OrderStatus apply(OrderStatus current, OrderAction action, Actor actor) {
        return switch (action) {
            case ACCEPT -> staff(actor, action, current, Set.of(OrderStatus.SUBMITTED), OrderStatus.ACCEPTED);
            case REJECT -> staff(actor, action, current, Set.of(OrderStatus.SUBMITTED), OrderStatus.REJECTED);
            case PREPARE -> staff(actor, action, current, Set.of(OrderStatus.ACCEPTED), OrderStatus.PREPARING);
            case MARK_READY -> staff(actor, action, current, Set.of(OrderStatus.PREPARING), OrderStatus.READY);
            case DELIVER -> staff(actor, action, current, Set.of(OrderStatus.READY), OrderStatus.DELIVERED);
            case CANCEL -> {
                // the employee may pull back an order the kitchen has started, for as long as its own cutoff allows;
                // the service checks that cutoff before it gets here
                Set<OrderStatus> allowed = Set.of(OrderStatus.SUBMITTED, OrderStatus.ACCEPTED, OrderStatus.PREPARING);
                if (!allowed.contains(current)) throw new DomainException("ORDER_NOT_CANCELLABLE: the order is " + current);
                yield OrderStatus.CANCELLED;
            }
        };
    }

    /** Rejecting or cancelling gives the money back: the ledger charge must be reversed. */
    public static boolean releasesMoney(OrderStatus next) {
        return next == OrderStatus.REJECTED || next == OrderStatus.CANCELLED;
    }

    private static OrderStatus staff(Actor actor, OrderAction action, OrderStatus current, Set<OrderStatus> from, OrderStatus to) {
        if (actor != Actor.STAFF) throw new DomainException("Only the vendor or an administrator can " + action);
        if (!from.contains(current)) throw new DomainException("Cannot " + action + " an order that is " + current);
        return to;
    }
}
