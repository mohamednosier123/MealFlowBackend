-- A member's share of a shared order, and the money they handed the organizer for it.
alter table ordering.group_order_members add column if not exists allowance_applied numeric(12,2) not null default 0;
alter table ordering.group_order_members add column if not exists paid_to_owner_at timestamptz;
alter table ordering.group_order_members add column if not exists paid_to_owner_amount numeric(12,2);
