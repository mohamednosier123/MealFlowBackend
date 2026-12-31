/*
 Demo data reset.

 What it does: clears everything the demo company has DONE, and leaves everything it IS. Orders, reservations,
 ledger movements, settlements, notifications and the AI drafts go. Employees, allowances, vendors, menu items,
 stock items, buffet items and providers stay. Afterwards the buffet is open again with stock, the kitchen has
 stock, and the wallets read as if nothing had been ordered today, because the spending they count is gone.

 Why it exists: a demo round that starts on top of half-finished orders and an empty daily allowance shows the
 person demoing the app's leftovers instead of the app.

 How to run it: scripts/demo-reset.sh (needs java and the postgres driver). Safe to run repeatedly.
 The company is the one admin@demo.local belongs to, so no id is hardcoded here. Two tables carry no tenant
 column at all (delivery_destinations, payment_webhook_events) and are cleared whole, which is right for a
 single-company demo database.
*/

-- one company at a time, found by its admin account

/* the ledger refuses to be edited by design: a posted entry is immutable. A demo reset is the one place where the
   history itself is being thrown away, so the guards are lifted for the length of this script and put back after. */
alter table ledger.ledger_entries disable trigger user;
alter table ledger.ledger_transactions disable trigger user;
delete from ai.draft_lines where draft_id in (select id from ai.drafts where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'));
delete from ai.messages where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ai.saved_order_lines where saved_order_id in (select id from ai.saved_orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'));
delete from buffet_reservation_items where reservation_id in (select id from buffet_reservations where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'));
delete from delivery_destinations;
delete from delivery_events where delivery_id in (select id from delivery_assignments where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'));
delete from delivery_location_history where delivery_id in (select id from delivery_assignments where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'));
delete from gifts.campaign_events where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from gifts.campaign_recipients where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from gifts.quotes where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from inventory.reservation_lines where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from inventory.stock_movements where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ledger.ledger_entries where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from maintenance.events where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from maintenance.offers where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from notification.notifications where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from office.inventory_transactions where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from office.order_events where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from office.order_items where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from office.payment_allocations where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from office.provider_credit where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ordering.group_order_lines where group_order_id in (select id from ordering.group_orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'));
delete from ordering.group_order_members where group_order_id in (select id from ordering.group_orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'));
delete from ordering.group_order_messages where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ordering.group_order_shares where group_order_id in (select id from ordering.group_orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'));
delete from ordering.order_calls where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ordering.order_items where order_id in (select id from ordering.orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'));
delete from ordering.order_ratings where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from public.notification_push_outbox where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from public.payment_intents where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from public.payment_webhook_events;
delete from public.recurring_orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from public.team_poll_votes where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from public.team_polls where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ai.drafts where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ai.saved_orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from buffet_reservations where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from delivery_assignments where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from gifts.campaigns where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ledger.ledger_transactions where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from maintenance.requests where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from office.ledger_entries where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from office.orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from office.payments where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ordering.group_orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from ordering.orders where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
delete from inventory.reservations where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');

/* the buffet is open again for the next three days, with the same menu and stock on the shelf */
update buffet_sessions set status = 'OPEN', starts_at = now() - interval '1 day', ends_at = now() + interval '3 days',
       updated_at = now()
 where id = (select b.id from buffet_sessions b
              where b.tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local')
              order by b.created_at desc limit 1);
update buffet_sessions set status = 'CLOSED'
 where status = 'OPEN'
   and id <> (select b.id from buffet_sessions b
               where b.tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local')
               order by b.created_at desc limit 1);
update buffet_items set quantity = 40 where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');
update buffet_items set quantity = 20 where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local') and quantity = 0;

/* the kitchen's shelf */
update inventory.stock_items set on_hand = 100, reserved = 0, updated_at = now() where tenant_id = (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local');

alter table ledger.ledger_entries enable trigger user;
alter table ledger.ledger_transactions enable trigger user;
