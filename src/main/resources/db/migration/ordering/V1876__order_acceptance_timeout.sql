-- A kitchen answers an order, or the order goes away. Five minutes after the order reaches the restaurant a reminder goes
-- out, and at ten the order is cancelled with the reason written on it, so nobody waits on a kitchen that never picked it
-- up. vendor_reminded_at is the mark that keeps the reminder to one.
alter table ordering.orders add column if not exists vendor_reminded_at timestamptz;

-- The sweep looks for orders still waiting for an answer, which is a small part of the table.
create index if not exists ix_orders_awaiting_answer on ordering.orders (tenant_id, created_at) where status = 'SUBMITTED';
