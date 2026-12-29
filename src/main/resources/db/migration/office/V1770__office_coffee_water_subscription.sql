-- Coffee and water as a monthly supply contract: the company buys the month's coffee and water for the pantry, the office boy
-- receives it and confirms what actually arrived, and the invoice lands on the company account - never on an employee's tab.

create table office.subscriptions (
    id uuid primary key,
    tenant_id uuid not null,
    product_id uuid not null references office.products(id),
    vendor_name varchar(160) not null,                 -- the supplier the company agreed with; free text, no catalogue vendor is involved
    quantity int not null check (quantity > 0),        -- what the contract buys every month
    unit_price numeric(19,4) not null check (unit_price >= 0),
    delivery_day int not null check (delivery_day between 1 and 28),   -- 28 so every month has the day, February included
    location_id uuid not null references office.locations(id),
    provider_employee_id uuid,                         -- the office boy who receives it; null = whoever serves that location
    status varchar(12) not null check (status in ('ACTIVE','PAUSED','ENDED')),
    starts_on date not null,
    ends_on date,
    note varchar(500),
    created_by uuid,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    check (ends_on is null or ends_on >= starts_on)
);
create index ix_office_subscriptions on office.subscriptions(tenant_id, status, delivery_day);

-- One row per month of a contract: the order the scheduler raises, and what the office boy confirmed at the door.
create table office.subscription_deliveries (
    id uuid primary key,
    tenant_id uuid not null,
    subscription_id uuid not null references office.subscriptions(id),
    period_month date not null,                        -- the first day of the month this delivery covers
    due_on date not null,
    status varchar(16) not null check (status in ('OPEN','CONFIRMED','SKIPPED','CANCELLED')),
    ordered_quantity int not null check (ordered_quantity > 0),
    delivered_quantity int check (delivered_quantity is null or delivered_quantity >= 0),
    unit_price numeric(19,4) not null check (unit_price >= 0),   -- the agreed price on the day the order was raised
    delivery_photo_url varchar(500),
    note varchar(300),
    confirmed_by uuid,
    confirmed_at timestamptz,
    created_at timestamptz not null default now(),
    unique (tenant_id, subscription_id, period_month)
);
create index ix_office_sub_deliveries_open on office.subscription_deliveries(tenant_id, status, due_on);

create table office.subscription_invoices (
    id uuid primary key,
    tenant_id uuid not null,
    subscription_id uuid not null references office.subscriptions(id),
    delivery_id uuid not null unique references office.subscription_deliveries(id),
    number varchar(40) not null,
    issued_on date not null,
    amount numeric(19,4) not null check (amount >= 0),
    currency varchar(3) not null default 'EGP',
    status varchar(12) not null check (status in ('ISSUED','PAID','VOID')),
    paid_at timestamptz,
    created_at timestamptz not null default now(),
    unique (tenant_id, number)
);
create index ix_office_sub_invoices on office.subscription_invoices(tenant_id, status, issued_on);

-- The company's own tab, kept apart from the employees' tabs: what the company owes for subscriptions and what it has paid.
-- Append-only, the same rule as office.ledger_entries: what the company owes is positive, what it paid is negative.
create table office.company_account_entries (
    id uuid primary key,
    tenant_id uuid not null,
    kind varchar(12) not null check (kind in ('INVOICE','PAYMENT','CREDIT')),
    amount numeric(19,4) not null check (amount <> 0),
    ref_type varchar(16),
    ref_id uuid,
    idempotency_key varchar(140) not null,
    memo varchar(300),
    created_by uuid,
    created_at timestamptz not null default now(),
    unique (tenant_id, idempotency_key),
    check ((kind = 'INVOICE' and amount > 0) or (kind in ('PAYMENT','CREDIT') and amount < 0))
);
create index ix_office_company_account on office.company_account_entries(tenant_id, created_at);

create function office.company_account_is_append_only() returns trigger language plpgsql as $$
begin raise exception 'office.company_account_entries is append-only'; end $$;
create trigger trg_office_company_account_no_update before update or delete on office.company_account_entries
    for each row execute function office.company_account_is_append_only();

-- row-level security, same rule as V1610
do $$
declare t text;
begin
 foreach t in array array['subscriptions','subscription_deliveries','subscription_invoices','company_account_entries'] loop
  execute format('alter table office.%I enable row level security', t);
  execute format($p$create policy tenant_isolation on office.%I
    using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)$p$, t);
 end loop;
end $$;
