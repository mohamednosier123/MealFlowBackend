-- Every status an order has been through, who moved it, and why. The order row only says where it is now; the
-- detail screen has to say how it got there.
create table if not exists ordering.order_status_history (
  id              uuid primary key,
  tenant_id       uuid        not null,
  order_id        uuid        not null references ordering.orders (id) on delete cascade,
  status          varchar(24) not null,
  at              timestamptz not null default now(),
  by_employee_id  uuid,
  reason          varchar(300)
);
create index if not exists ix_order_status_history on ordering.order_status_history (tenant_id, order_id, at);

-- Orders that already exist start their history where they stand now, so no order opens on an empty timeline.
insert into ordering.order_status_history (id, tenant_id, order_id, status, at, by_employee_id, reason)
select gen_random_uuid(), o.tenant_id, o.id, o.status, o.created_at, o.employee_id, null
  from ordering.orders o
 where not exists (select 1 from ordering.order_status_history h where h.order_id = o.id);
