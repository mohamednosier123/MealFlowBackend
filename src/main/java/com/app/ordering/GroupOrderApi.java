package com.app.ordering;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GroupOrderApi {
    /** Starts a shared order at a vendor. The creator is the first participant and gets a share code to give to colleagues. */
    GroupOrderView create(UUID tenantId, UUID organizerId, UUID vendorId, String title, Instant closesAt);
    default GroupOrderView create(UUID tenantId,UUID organizerId,UUID vendorId,String title){
        return create(tenantId,organizerId,vendorId,title,null);
    }

    /** Joins with the share code. Possible until the kitchen has finished. */
    GroupOrderView join(UUID tenantId, UUID employeeId, String shareCode);

    /** Adds a colleague directly; they will see the order under their shared orders. */
    GroupOrderView invite(UUID tenantId, UUID actorId, UUID groupOrderId, UUID employeeId);

    /** Sets everything this person wants (replacing their previous list). Quantity 0 removes an item. */
    GroupOrderView setMyItems(UUID tenantId, UUID employeeId, UUID groupOrderId, List<OrderLineInput> items);

    /** Any participant can confirm. From then on the order is with the vendor and the money is charged. */
    GroupOrderView confirm(UUID tenantId, UUID employeeId, UUID groupOrderId);

    /** Only the organizer, and only before the vendor accepts. */
    GroupOrderView cancel(UUID tenantId, UUID employeeId, UUID groupOrderId);

    /** A member who joined someone else's shared order takes their items and goes, before it is sent to the vendor. */
    GroupOrderView leave(UUID tenantId, UUID employeeId, UUID groupOrderId);

    /** The organizer records that a member handed over their share. Pressing it again changes nothing. */
    GroupOrderView markPaidToOwner(UUID tenantId, UUID actorId, UUID groupOrderId, UUID memberEmployeeId);

    Optional<GroupOrderView> find(UUID tenantId, UUID groupOrderId);

    List<GroupOrderSummary> mine(UUID tenantId, UUID employeeId, int page, int size);

    /** For vendor managers and administrators. */
    List<GroupOrderView> forStaff(UUID tenantId, GroupOrderStatus status, int page, int size);

    /**
     * Turns an order the employee already placed into a shared one (same items, same status), so colleagues can add theirs.
     * The individual charge is reversed and replaced by the shared order's charges in one transaction. Possible until the kitchen has finished.
     */
    GroupOrderView shareOrder(UUID tenantId, UUID employeeId, UUID orderId);

    /** The chat of the order: typed messages and system messages, oldest first. Participants only. */
    List<GroupMessageView> messages(UUID tenantId, UUID employeeId, UUID groupOrderId, Instant after);

    GroupMessageView sendMessage(UUID tenantId, UUID employeeId, UUID groupOrderId, String text);

    /** Asks everyone who has not added items yet to do so (a chat message plus a notification to each of them). */
    void nudge(UUID tenantId, UUID employeeId, UUID groupOrderId);

    GroupOrderView transition(UUID tenantId, UUID groupOrderId, OrderAction action, UUID actorEmployeeId);
}
