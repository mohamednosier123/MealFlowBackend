-- The delivery fee belongs to whoever delivered the food: the vendor when the restaurant sends it,
-- the driver when the company's own driver does. The driver's share is a debt the company owes him,
-- kept per delivery so a second status update can never double it.

create table delivery.driver_earnings (
  id                 uuid primary key,
  tenant_id          uuid not null,
  delivery_id        uuid not null,
  order_id           uuid not null,
  driver_user_id     uuid not null,
  driver_employee_id uuid not null,
  amount             numeric(12,2) not null check (amount >= 0),
  currency           varchar(3) not null default 'EGP',
  status             varchar(16) not null default 'ACCRUED',
  payout_reference   varchar(180),
  created_at         timestamptz not null default now(),
  paid_at            timestamptz,
  constraint ux_driver_earnings_delivery unique (tenant_id, delivery_id)
);
create index ix_driver_earnings_driver on delivery.driver_earnings (tenant_id, driver_user_id, created_at desc);

alter table delivery.driver_earnings enable row level security;
alter table delivery.driver_earnings force row level security;
create policy tenant_isolation on delivery.driver_earnings
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Who delivers: the restaurant or a driver of ours. No row means VENDOR, which is how the app has always worked.
create table delivery.company_delivery_settings (
  tenant_id     uuid primary key,
  delivery_mode varchar(16) not null default 'VENDOR' check (delivery_mode in ('VENDOR','COMPANY_DRIVER')),
  updated_at    timestamptz not null default now()
);

alter table delivery.company_delivery_settings enable row level security;
alter table delivery.company_delivery_settings force row level security;
create policy tenant_isolation on delivery.company_delivery_settings
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
