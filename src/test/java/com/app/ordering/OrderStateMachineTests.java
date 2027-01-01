package com.app.ordering;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.app.ordering.domain.Actor;
import com.app.ordering.domain.OrderStateMachine;
import com.app.shared.DomainException;
import org.junit.jupiter.api.Test;

class OrderStateMachineTests {

    @Test
    void theHappyPathGoesThroughEveryStatus() {
        OrderStatus s = OrderStatus.SUBMITTED;
        s = OrderStateMachine.apply(s, OrderAction.ACCEPT, Actor.STAFF);
        assertEquals(OrderStatus.ACCEPTED, s);
        s = OrderStateMachine.apply(s, OrderAction.PREPARE, Actor.STAFF);
        s = OrderStateMachine.apply(s, OrderAction.MARK_READY, Actor.STAFF);
        s = OrderStateMachine.apply(s, OrderAction.DELIVER, Actor.STAFF);
        assertEquals(OrderStatus.DELIVERED, s);
    }

    @Test
    void anEmployeeCancelsOnHisOwnUntilTheKitchenStartsPreparing() {
        assertEquals(OrderStatus.CANCELLED, OrderStateMachine.apply(OrderStatus.SUBMITTED, OrderAction.CANCEL, Actor.EMPLOYEE));
        // accepted is still his call: the kitchen said yes, it has not started
        assertEquals(OrderStatus.CANCELLED, OrderStateMachine.apply(OrderStatus.ACCEPTED, OrderAction.CANCEL, Actor.EMPLOYEE));
        // preparing is not: the food is being made, so he asks and the kitchen answers
        for (OrderStatus s : new OrderStatus[] {OrderStatus.PREPARING, OrderStatus.READY, OrderStatus.DELIVERED}) {
            OrderStatus current = s;
            assertThrows(DomainException.class, () -> OrderStateMachine.apply(current, OrderAction.CANCEL, Actor.EMPLOYEE));
        }
    }

    @Test
    void staffCanCancelUntilTheOrderIsReady() {
        for (OrderStatus s : new OrderStatus[] {OrderStatus.SUBMITTED, OrderStatus.ACCEPTED, OrderStatus.PREPARING}) {
            assertEquals(OrderStatus.CANCELLED, OrderStateMachine.apply(s, OrderAction.CANCEL, Actor.STAFF));
        }
        assertThrows(DomainException.class, () -> OrderStateMachine.apply(OrderStatus.READY, OrderAction.CANCEL, Actor.STAFF));
    }

    @Test
    void employeesCannotRunTheKitchen() {
        for (OrderAction a : new OrderAction[] {OrderAction.ACCEPT, OrderAction.REJECT, OrderAction.PREPARE, OrderAction.MARK_READY, OrderAction.DELIVER}) {
            OrderAction action = a;
            assertThrows(DomainException.class, () -> OrderStateMachine.apply(OrderStatus.SUBMITTED, action, Actor.EMPLOYEE));
        }
    }

    @Test
    void stepsCannotBeSkippedOrRepeated() {
        assertThrows(DomainException.class, () -> OrderStateMachine.apply(OrderStatus.SUBMITTED, OrderAction.PREPARE, Actor.STAFF));
        assertThrows(DomainException.class, () -> OrderStateMachine.apply(OrderStatus.ACCEPTED, OrderAction.ACCEPT, Actor.STAFF));
        assertThrows(DomainException.class, () -> OrderStateMachine.apply(OrderStatus.DELIVERED, OrderAction.DELIVER, Actor.STAFF));
        assertThrows(DomainException.class, () -> OrderStateMachine.apply(OrderStatus.REJECTED, OrderAction.ACCEPT, Actor.STAFF));
        assertThrows(DomainException.class, () -> OrderStateMachine.apply(OrderStatus.CANCELLED, OrderAction.CANCEL, Actor.STAFF));
    }

    @Test
    void onlyRejectionAndCancellationReleaseTheMoney() {
        assertTrue(OrderStateMachine.releasesMoney(OrderStatus.REJECTED));
        assertTrue(OrderStateMachine.releasesMoney(OrderStatus.CANCELLED));
        for (OrderStatus s : new OrderStatus[] {OrderStatus.SUBMITTED, OrderStatus.ACCEPTED, OrderStatus.PREPARING, OrderStatus.READY, OrderStatus.DELIVERED}) {
            assertTrue(!OrderStateMachine.releasesMoney(s));
        }
    }
}
