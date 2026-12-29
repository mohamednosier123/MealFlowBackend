-- The platform earns on both sides: a rate on what the company is charged, and a rate on what the office boy sells.
-- The rates are settings, not constants, and every fee is recorded so it can be reported later.
alter table office.settings add column platform_rate_company numeric(5,4) not null default 0 check (platform_rate_company between 0 and 1);
alter table office.settings add column platform_rate_provider numeric(5,4) not null default 0 check (platform_rate_provider between 0 and 1);

create table office.platform_fees (
    id uuid primary key,
    tenant_id uuid not null,
    side varchar(12) not null check (side in ('COMPANY','PROVIDER')),
    ref_type varchar(16) not null,
    ref_id uuid not null,
    base_amount numeric(19,4) not null check (base_amount >= 0),
    rate numeric(5,4) not null check (rate between 0 and 1),
    fee_amount numeric(19,4) not null check (fee_amount >= 0),
    created_at timestamptz not null default now(),
    unique (tenant_id, side, ref_type, ref_id)
);
create index ix_office_platform_fees_tenant on office.platform_fees(tenant_id, created_at desc);
