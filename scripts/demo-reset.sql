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


/* the two departments arrived with their Arabic name already destroyed (every character replaced by U+FFFD), so the
   name is set here to what the demo needs it to say; the ids are the two the company already has */
update company.departments set name = 'قسم التكنولوجيا' where id = '18bfd879-103e-45d3-a43e-6b5c24a80e32';
update company.departments set name = 'قسم المالية' where id = '76cb8e74-a587-475a-aa5b-f88df77b2ba0';


/* five colleagues the demo shows by name: same password as the other demo accounts (ChangeMe-123!), created only if
   they are not there, so running the reset twice never duplicates them */

insert into identity.users(id, tenant_id, email, password_hash, active) select 'a1000000-0000-4000-8000-000000000001', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'ahmed@demo.local', (select password_hash from identity.users where email = 'employee@demo.local' limit 1), true where not exists (select 1 from identity.users where email = 'ahmed@demo.local');
insert into company.employees(id, tenant_id, user_id, department_id, full_name, email, active) select 'b1000000-0000-4000-8000-000000000001', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'a1000000-0000-4000-8000-000000000001', '18bfd879-103e-45d3-a43e-6b5c24a80e32', 'أحمد سيد', 'ahmed@demo.local', true where not exists (select 1 from company.employees where email = 'ahmed@demo.local');
insert into identity.user_roles(user_id, role) select 'a1000000-0000-4000-8000-000000000001', 'EMPLOYEE' where not exists (select 1 from identity.user_roles where user_id = 'a1000000-0000-4000-8000-000000000001' and role = 'EMPLOYEE');
insert into identity.users(id, tenant_id, email, password_hash, active) select 'a1000000-0000-4000-8000-000000000002', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'mona@demo.local', (select password_hash from identity.users where email = 'employee@demo.local' limit 1), true where not exists (select 1 from identity.users where email = 'mona@demo.local');
insert into company.employees(id, tenant_id, user_id, department_id, full_name, email, active) select 'b1000000-0000-4000-8000-000000000002', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'a1000000-0000-4000-8000-000000000002', '18bfd879-103e-45d3-a43e-6b5c24a80e32', 'منى عبد الرحمن', 'mona@demo.local', true where not exists (select 1 from company.employees where email = 'mona@demo.local');
insert into identity.user_roles(user_id, role) select 'a1000000-0000-4000-8000-000000000002', 'EMPLOYEE' where not exists (select 1 from identity.user_roles where user_id = 'a1000000-0000-4000-8000-000000000002' and role = 'EMPLOYEE');
insert into identity.users(id, tenant_id, email, password_hash, active) select 'a1000000-0000-4000-8000-000000000003', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'karim@demo.local', (select password_hash from identity.users where email = 'employee@demo.local' limit 1), true where not exists (select 1 from identity.users where email = 'karim@demo.local');
insert into company.employees(id, tenant_id, user_id, department_id, full_name, email, active) select 'b1000000-0000-4000-8000-000000000003', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'a1000000-0000-4000-8000-000000000003', '18bfd879-103e-45d3-a43e-6b5c24a80e32', 'كريم فتحي', 'karim@demo.local', true where not exists (select 1 from company.employees where email = 'karim@demo.local');
insert into identity.user_roles(user_id, role) select 'a1000000-0000-4000-8000-000000000003', 'EMPLOYEE' where not exists (select 1 from identity.user_roles where user_id = 'a1000000-0000-4000-8000-000000000003' and role = 'EMPLOYEE');
insert into identity.users(id, tenant_id, email, password_hash, active) select 'a1000000-0000-4000-8000-000000000004', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'sara@demo.local', (select password_hash from identity.users where email = 'employee@demo.local' limit 1), true where not exists (select 1 from identity.users where email = 'sara@demo.local');
insert into company.employees(id, tenant_id, user_id, department_id, full_name, email, active) select 'b1000000-0000-4000-8000-000000000004', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'a1000000-0000-4000-8000-000000000004', '76cb8e74-a587-475a-aa5b-f88df77b2ba0', 'سارة منصور', 'sara@demo.local', true where not exists (select 1 from company.employees where email = 'sara@demo.local');
insert into identity.user_roles(user_id, role) select 'a1000000-0000-4000-8000-000000000004', 'EMPLOYEE' where not exists (select 1 from identity.user_roles where user_id = 'a1000000-0000-4000-8000-000000000004' and role = 'EMPLOYEE');
insert into identity.users(id, tenant_id, email, password_hash, active) select 'a1000000-0000-4000-8000-000000000005', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'hesham@demo.local', (select password_hash from identity.users where email = 'employee@demo.local' limit 1), true where not exists (select 1 from identity.users where email = 'hesham@demo.local');
insert into company.employees(id, tenant_id, user_id, department_id, full_name, email, active) select 'b1000000-0000-4000-8000-000000000005', (select e.tenant_id from company.employees e join identity.users u on u.id = e.user_id where u.email = 'admin@demo.local'), 'a1000000-0000-4000-8000-000000000005', '76cb8e74-a587-475a-aa5b-f88df77b2ba0', 'هشام علي', 'hesham@demo.local', true where not exists (select 1 from company.employees where email = 'hesham@demo.local');
insert into identity.user_roles(user_id, role) select 'a1000000-0000-4000-8000-000000000005', 'EMPLOYEE' where not exists (select 1 from identity.user_roles where user_id = 'a1000000-0000-4000-8000-000000000005' and role = 'EMPLOYEE');
alter table ledger.ledger_entries enable trigger user;
alter table ledger.ledger_transactions enable trigger user;
