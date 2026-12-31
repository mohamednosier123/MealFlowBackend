/*
 Demo data reset.

 What it does: clears everything the demo tenant has DONE, and leaves everything it IS. Orders, reservations,
 ledger movements, settlements, notifications and the AI drafts go; employees, allowances, vendors, menu items,
 stock items, buffet items and providers stay. Afterwards the buffet is open again with stock, the kitchen has
 stock, and the wallets read as if nothing had been ordered today, because the spending they count is gone.

 Why it exists: a demo round that starts on top of fourteen half-finished orders and an empty daily allowance
 shows the person demoing the app's leftovers instead of the app.

 How to run it: scripts/demo-reset.sh (needs java and the postgres driver). It is safe to run repeatedly.
 It touches one tenant only: DEMO_TENANT below. Change that id to reset a different company.
*/

-- one tenant at a time
delete from ai.draft_lines where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ai.messages where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ai.saved_order_lines where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from buffet_reservation_items where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from delivery_destinations where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from delivery_events where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from delivery_location_history where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from gifts.campaign_events where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from gifts.campaign_recipients where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from gifts.quotes where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from inventory.reservation_lines where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from inventory.stock_movements where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ledger.ledger_entries where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from maintenance.events where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from maintenance.offers where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from notification.notifications where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from office.inventory_transactions where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from office.order_events where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from office.order_items where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from office.payment_allocations where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from office.provider_credit where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ordering.group_order_lines where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ordering.group_order_members where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ordering.group_order_messages where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ordering.group_order_shares where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ordering.order_calls where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ordering.order_items where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ordering.order_ratings where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from public.notification_push_outbox where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from public.payment_intents where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from public.payment_webhook_events where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from public.recurring_orders where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from public.team_poll_votes where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from public.team_polls where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ai.drafts where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ai.saved_orders where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from buffet_reservations where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from delivery_assignments where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from gifts.campaigns where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ledger.ledger_transactions where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from maintenance.requests where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from office.ledger_entries where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from office.orders where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from office.payments where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ordering.group_orders where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from ordering.orders where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
delete from inventory.reservations where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';

/* the buffet is open again for the next three days, with the same menu and stock on the shelf */
update buffet_sessions set status = 'OPEN', starts_at = now() - interval '1 day', ends_at = now() + interval '3 days',
       updated_at = now() where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
update buffet_items set quantity = 40 where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
update buffet_items set quantity = 20 where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16' and quantity = 0;

/* the kitchen's shelf */
update inventory.stock_items set on_hand = 100, reserved = 0, updated_at = now() where tenant_id = '555898b4-9906-46ca-bac9-8cd4c03f7f16';
