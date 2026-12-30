-- Every vendor the coordinator invites sends their own price, in their own words. The coordinator sees the offers side by
-- side and picks one; the administrator approves that price. Nobody on the company side types a vendor's price, so the
-- number always comes from the vendor who will do the work.
create table if not exists maintenance.offers (
    id          uuid primary key,
    tenant_id   uuid not null,
    request_id  uuid not null references maintenance.requests (id) on delete cascade,
    vendor_id   uuid not null references vendor.vendors (id),
    amount      numeric(19,4),
    note        varchar(300),
    status      varchar(16) not null default 'INVITED',
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    unique (request_id, vendor_id)
);
create index if not exists ix_maintenance_offers_request on maintenance.offers (tenant_id, request_id);
create index if not exists ix_maintenance_offers_vendor on maintenance.offers (tenant_id, vendor_id, status);

alter table maintenance.offers drop constraint if exists offers_status_check;
alter table maintenance.offers add constraint offers_status_check check (status in ('INVITED','OFFERED','SELECTED','NOT_CHOSEN'));

alter table maintenance.offers enable row level security;
alter table maintenance.offers force row level security;
drop policy if exists tenant_isolation on maintenance.offers;
create policy tenant_isolation on maintenance.offers
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- The request now moves through offers: vendors invited, offers in, one chosen, then the administrator approves.
alter table maintenance.requests drop constraint if exists requests_status_check;
alter table maintenance.requests add constraint requests_status_check check (status in (
    'REQUESTED', 'APPROVED', 'ASSIGNED', 'DECLINED', 'QUOTED', 'SELECTED', 'PRICE_APPROVED', 'DONE', 'CONFIRMED', 'PAID', 'REJECTED', 'CANCELLED'));

-- The offer the request was created from before offers existed: keep it as the first offer so old requests still read.
insert into maintenance.offers (id, tenant_id, request_id, vendor_id, amount, note, status, created_at, updated_at)
select gen_random_uuid(), m.tenant_id, m.id, m.vendor_id, m.quote_amount, m.quote_note,
       case when m.status in ('PRICE_APPROVED','DONE','CONFIRMED','PAID') then 'SELECTED' else 'OFFERED' end,
       coalesce(m.assigned_at, m.created_at), now()
from maintenance.requests m
where m.vendor_id is not null and m.quote_amount is not null
on conflict (request_id, vendor_id) do nothing;
