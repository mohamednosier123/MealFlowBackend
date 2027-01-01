package com.app.ordering.domain;

import com.app.ordering.OrderAction;
import com.app.ordering.OrderStatus;
import com.app.shared.DomainException;
import java.util.Set;

/**
 * SUBMITTED -> ACCEPTED -> PREPARING -> READY -> DELIVERED, with REJECTED (vendor) and CANCELLED as exits.
 * Employees may cancel on their own until the kitchen starts preparing; after that they ask the kitchen. Staff (vendor
 * manager, administrator) may cancel until PREPARING ends.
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
                // Before the kitchen starts, cancelling is the employee's own call, and the service checks the order's
                // cutoff before it gets here. Once PREPARING the food is being made: the employee asks the kitchen and the
                // kitchen answers, so this door is closed to him.
                Set<OrderStatus> allowed = actor == Actor.EMPLOYEE
                        ? Set.of(OrderStatus.SUBMITTED, OrderStatus.ACCEPTED)
                        : Set.of(OrderStatus.SUBMITTED, OrderStatus.ACCEPTED, OrderStatus.PREPARING);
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
