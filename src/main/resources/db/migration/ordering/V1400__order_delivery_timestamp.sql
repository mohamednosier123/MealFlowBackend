alter table ordering.orders add column delivered_at timestamptz;
update ordering.orders set delivered_at=created_at where status='DELIVERED';
create index ix_orders_delivered_at on ordering.orders(tenant_id,employee_id,delivered_at desc) where delivered_at is not null;
