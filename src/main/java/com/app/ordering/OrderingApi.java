package com.app.ordering;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderingApi {
    /** Places an order for an employee. With the same idempotency key a retry returns the original order and charges nothing twice. */
    OrderView placeOrder(UUID tenantId, UUID employeeId, PlaceOrderCommand command, String idempotencyKey);

    /** Preview of the price and subsidy for this employee; uses the same code path as placeOrder. */
    OrderQuoteView quote(UUID tenantId, UUID employeeId, PlaceOrderCommand command);

    Optional<OrderView> findOrder(UUID tenantId, UUID orderId);

    List<OrderView> myOrders(UUID tenantId, UUID employeeId, int page, int size);

    /** For vendor managers and administrators. Status may be null (all). */
    List<OrderView> orders(UUID tenantId, OrderStatus status, int page, int size);
    /** The orders of specific vendors only, for a vendor manager scoped to their own restaurant. */
    List<OrderView> orders(UUID tenantId, OrderStatus status, java.util.Collection<UUID> vendorIds, int page, int size);

    /** The employee cancels their own order (only while it is still SUBMITTED). */
    OrderView cancelOwn(UUID tenantId, UUID employeeId, UUID orderId);

    /** The employee changes their own order's items or note, up to the order's cutoff. Prices are recomputed by the backend. */
    OrderView editOwn(UUID tenantId, UUID employeeId, UUID orderId, PlaceOrderCommand command);

    /** The kitchen answers the employee's cancel request: true cancels the order, false lets it run. */
    OrderView decideCancelRequest(UUID tenantId, UUID orderId, UUID actorEmployeeId, boolean accept);

    /**
     * The kitchen calls an order off after it has started. The employee gets their money back, the company's share is
     * released, any pending payment is cancelled, and the reason is kept with the order and its history.
     */
    OrderView vendorCancel(UUID tenantId, UUID orderId, UUID actorEmployeeId, String reason);

    /** Vendor manager or administrator moves an order forward, rejects it, or cancels it. */
    OrderView transition(UUID tenantId, UUID orderId, OrderAction action, UUID actorEmployeeId);

    /**
     * The same move, with the reason the person gave. A rejection with no reason tells the employee nothing, so the
     * reason is carried through and kept on the order.
     */
    default OrderView transition(UUID tenantId, UUID orderId, OrderAction action, UUID actorEmployeeId, String reason) {
        return transition(tenantId, orderId, action, actorEmployeeId);
    }
}
