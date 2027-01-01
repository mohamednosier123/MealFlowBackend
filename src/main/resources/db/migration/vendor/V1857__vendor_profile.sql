-- A restaurant is more than a name and a price list: it has a face (logo), an address people drive to, hours it
-- actually opens, a switch to stop taking orders for an hour without closing the account, its own delivery rules,
-- and the commercial terms the company agreed with it. Those live in one profile, not scattered over the vendor row.

create table if not exists vendor.vendor_profiles (
  tenant_id          uuid not null,
  vendor_id          uuid not null,
  logo_url           varchar(500),
  address            varchar(300),
  latitude           numeric(9,6),
  longitude          numeric(9,6),
  manager_name       varchar(160),
  manager_phone      varchar(32),
  opens_at           time,
  closes_at          time,
  paused             boolean not null default false,
  pause_reason       varchar(200),
  paused_until       timestamptz,
  delivery_areas     varchar(500),
  own_drivers        boolean not null default false,
  commission_rate    numeric(5,4) not null default 0,
  settlement_cycle   varchar(16) not null default 'WEEKLY',
  min_order_amount   numeric(12,2) not null default 0,
  updated_at         timestamptz not null default now(),
  primary key (tenant_id, vendor_id)
);

alter table vendor.vendor_profiles enable row level security;
alter table vendor.vendor_profiles force row level security;
create policy tenant_isolation on vendor.vendor_profiles
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- A restaurant's own drivers: when it has them, its orders are offered to them before any other driver.
create table if not exists vendor.vendor_drivers (
  tenant_id   uuid not null,
  vendor_id   uuid not null,
  employee_id uuid not null,
  created_at  timestamptz not null default now(),
  primary key (tenant_id, vendor_id, employee_id)
);

alter table vendor.vendor_drivers enable row level security;
alter table vendor.vendor_drivers force row level security;
create policy tenant_isolation on vendor.vendor_drivers
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Every restaurant that already exists gets a profile row with the defaults, so no screen has to cope with a
-- restaurant that has no file yet. Its name, price list and delivery setting stay where they are.
insert into vendor.vendor_profiles (tenant_id, vendor_id)
select v.tenant_id, v.id from vendor.vendors v
on conflict (tenant_id, vendor_id) do nothing;
