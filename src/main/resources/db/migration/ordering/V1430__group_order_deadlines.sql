alter table ordering.group_orders add column closes_at timestamptz;
create index ix_group_orders_open_deadlines on ordering.group_orders(closes_at) where status='OPEN' and closes_at is not null;
