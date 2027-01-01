-- Once the kitchen has started, the employee cannot call the order off on his own any more: he asks, and the kitchen
-- answers. The order keeps its status while the question is open, so nothing else in the system has to learn a new one.
alter table ordering.orders add column if not exists cancel_requested_at timestamptz;
alter table ordering.orders add column if not exists cancel_request_status varchar(12);

alter table ordering.orders drop constraint if exists orders_cancel_request_status_check;
alter table ordering.orders add constraint orders_cancel_request_status_check
    check (cancel_request_status is null or cancel_request_status in ('PENDING','APPROVED','REJECTED'));

create index if not exists ix_orders_cancel_request on ordering.orders (tenant_id, cancel_request_status);
