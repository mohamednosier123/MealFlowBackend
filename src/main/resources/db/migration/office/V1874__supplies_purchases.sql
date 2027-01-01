-- Office stock bought from a registered supplier: tea, sugar, paper, desk supplies. What the office boy buys with his
-- own money outside the app is not recorded anywhere - that is the company's rule - so this table is only for what the
-- company bought from a supplier it has an account with. Each row is one bill, and the supplies settlement collects
-- them by period: monthly or one-off, it makes no difference to the money.
create table office.supplies_purchases (
    id                   uuid primary key,
    tenant_id            uuid not null,
    vendor_id            uuid not null references vendor.vendors (id),
    vendor_name          varchar(200) not null,     -- the supplier's name when the purchase was recorded, so an old bill still says who it was from
    purchased_on         date not null,
    amount               numeric(19,4) not null check (amount > 0),
    item                 varchar(200),              -- tea, sugar, paper: what was bought, when it is worth saying
    note                 varchar(500),
    recorded_by          uuid not null,
    recorded_by_supplier boolean not null default false,   -- true when the supplier himself said what he delivered
    idempotency_key      varchar(120),
    created_at           timestamptz not null default now(),
    unique (tenant_id, idempotency_key)
);
create index ix_supplies_purchases_vendor on office.supplies_purchases (tenant_id, vendor_id, purchased_on desc);

alter table office.supplies_purchases enable row level security;
alter table office.supplies_purchases force row level security;
create policy tenant_isolation on office.supplies_purchases
    using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
