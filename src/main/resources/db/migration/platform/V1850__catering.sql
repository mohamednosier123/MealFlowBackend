create schema if not exists catering;

create table catering.events (
  id                uuid primary key,
  tenant_id         uuid not null,
  title             varchar(160) not null,
  event_date        date not null,
  headcount         integer not null check (headcount > 0),
  per_person_budget numeric(12,2) not null check (per_person_budget >= 0),
  status            varchar(24) not null default 'DRAFT',
  selected_offer_id uuid,
  invoice_number    varchar(64),
  approved_by       uuid,
  approved_at       timestamptz,
  received_at       timestamptz,
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now()
);
create index ix_catering_events on catering.events (tenant_id, event_date desc);

create table catering.offers (
  id            uuid primary key,
  tenant_id     uuid not null,
  event_id      uuid not null references catering.events (id) on delete cascade,
  vendor_id     uuid not null,
  vendor_name   varchar(160) not null,
  per_person    numeric(12,2) not null check (per_person >= 0),
  total         numeric(12,2) not null check (total >= 0),
  menu_summary  varchar(1000),
  selected      boolean not null default false,
  created_at    timestamptz not null default now()
);
create index ix_catering_offers on catering.offers (tenant_id, event_id);

-- A catering event is money the company spends, never the employee's allowance: nothing here touches a wallet.
alter table catering.events enable row level security;
alter table catering.events force row level security;
create policy tenant_isolation on catering.events
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

alter table catering.offers enable row level security;
alter table catering.offers force row level security;
create policy tenant_isolation on catering.offers
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
