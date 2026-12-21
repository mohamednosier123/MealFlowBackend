-- Office Services & Internal Marketplace: products people buy inside their own company, requests for things not in stock,
-- and the employee tab (an append-only ledger) that records what each employee owes and has paid.
create schema if not exists office;

create table office.settings (
 tenant_id uuid primary key,
 enabled boolean not null default false,
 pay_later_enabled boolean not null default true,
 pay_immediately_enabled boolean not null default true,
 settlement_period varchar(8) not null default 'WEEKLY' check (settlement_period in ('WEEKLY','MONTHLY')),
 week_start varchar(9) not null default 'SATURDAY',
 default_credit_limit numeric(19,4) check (default_credit_limit is null or default_credit_limit >= 0),
 updated_at timestamptz not null default now()
);

create table office.locations (
 id uuid primary key, tenant_id uuid not null, parent_id uuid references office.locations(id),
 name varchar(120) not null, kind varchar(16) not null default 'AREA', active boolean not null default true
);
create index ix_office_locations on office.locations(tenant_id, parent_id);

create table office.categories (
 id uuid primary key, tenant_id uuid not null, name varchar(120) not null, sort_order int not null default 0, active boolean not null default true,
 unique (tenant_id, name)
);

create table office.products (
 id uuid primary key, tenant_id uuid not null, category_id uuid not null references office.categories(id),
 name varchar(160) not null, description varchar(500), price numeric(19,4) not null check (price >= 0), image_url varchar(500),
 available boolean not null default true, track_stock boolean not null default true, made_to_order boolean not null default false,
 stock_qty int not null default 0 check (stock_qty >= 0), min_stock int not null default 0 check (min_stock >= 0),
 created_at timestamptz not null default now(), updated_at timestamptz not null default now(),
 unique (tenant_id, name)
);
create index ix_office_products on office.products(tenant_id, category_id);

create table office.inventory_transactions (
 id uuid primary key, tenant_id uuid not null, product_id uuid not null references office.products(id),
 delta int not null, balance_after int not null,
 reason varchar(20) not null check (reason in ('RESTOCK','SALE','CANCEL_RESTORE','ADJUSTMENT','REFUND_RESTORE')),
 ref_type varchar(16), ref_id uuid, by_user uuid, at timestamptz not null default now()
);
create index ix_office_inventory on office.inventory_transactions(tenant_id, product_id, at);

create table office.providers (tenant_id uuid not null, employee_id uuid primary key, active boolean not null default true);
create table office.provider_scopes (
 tenant_id uuid not null, employee_id uuid not null, location_id uuid not null references office.locations(id),
 primary key (employee_id, location_id)
);
create table office.employee_accounts (
 tenant_id uuid not null, employee_id uuid primary key, credit_limit numeric(19,4) check (credit_limit is null or credit_limit >= 0), updated_at timestamptz not null default now()
);

create table office.orders (
 id uuid primary key, tenant_id uuid not null, employee_id uuid not null, location_id uuid not null references office.locations(id), location_note varchar(300),
 status varchar(24) not null check (status in ('PENDING','ACCEPTED','PREPARING','READY_FOR_DELIVERY','OUT_FOR_DELIVERY','DELIVERED','CANCELLED','REJECTED')),
 payment_method varchar(12) not null check (payment_method in ('IMMEDIATE','TAB')),
 subtotal numeric(19,4) not null check (subtotal >= 0), total numeric(19,4) not null check (total >= 0),
 note varchar(500), reject_reason varchar(300), provider_employee_id uuid, idempotency_key varchar(120),
 created_at timestamptz not null default now(), accepted_at timestamptz, ready_at timestamptz, delivered_at timestamptz, cancelled_at timestamptz,
 unique (tenant_id, idempotency_key)
);
create index ix_office_orders_emp on office.orders(tenant_id, employee_id, created_at desc);
create index ix_office_orders_status on office.orders(tenant_id, status);

create table office.order_items (
 id uuid primary key, tenant_id uuid not null, order_id uuid not null references office.orders(id) on delete cascade,
 product_id uuid not null references office.products(id), name varchar(160) not null,
 unit_price numeric(19,4) not null, quantity int not null check (quantity > 0), line_total numeric(19,4) not null
);
create index ix_office_order_items on office.order_items(order_id);

create table office.order_events (
 id uuid primary key, tenant_id uuid not null, order_id uuid not null references office.orders(id) on delete cascade,
 from_status varchar(24), to_status varchar(24) not null, by_user uuid, note varchar(300), at timestamptz not null default now()
);

create table office.requests (
 id uuid primary key, tenant_id uuid not null, employee_id uuid not null, name varchar(160) not null, description varchar(800),
 quantity int not null check (quantity > 0), photo_url varchar(500), note varchar(500),
 location_id uuid not null references office.locations(id), location_note varchar(300),
 payment_method varchar(12) not null check (payment_method in ('IMMEDIATE','TAB')),
 status varchar(24) not null check (status in ('REQUESTED','UNDER_REVIEW','PRICE_PROPOSED','APPROVED','PURCHASING','READY','DELIVERED','REJECTED','UNAVAILABLE','CANCELLED')),
 provider_employee_id uuid, reject_reason varchar(300), alternative varchar(300), idempotency_key varchar(120),
 created_at timestamptz not null default now(), updated_at timestamptz not null default now(), delivered_at timestamptz,
 unique (tenant_id, idempotency_key)
);
create index ix_office_requests on office.requests(tenant_id, employee_id, created_at desc);

-- every price the provider proposes; the employee approves one specific quotation, never "whatever the price becomes"
create table office.quotations (
 id uuid primary key, tenant_id uuid not null, request_id uuid not null references office.requests(id) on delete cascade,
 version int not null, total numeric(19,4) not null check (total >= 0), note varchar(300),
 status varchar(12) not null check (status in ('PROPOSED','APPROVED','DECLINED','SUPERSEDED')),
 proposed_by uuid, proposed_at timestamptz not null default now(), decided_at timestamptz,
 unique (request_id, version)
);
create table office.request_events (
 id uuid primary key, tenant_id uuid not null, request_id uuid not null references office.requests(id) on delete cascade,
 from_status varchar(24), to_status varchar(24) not null, by_user uuid, note varchar(300), at timestamptz not null default now()
);

-- THE record of money: nothing here is ever updated or deleted. Charges are positive, payments and refunds are negative.
create table office.ledger_entries (
 id uuid primary key, tenant_id uuid not null, employee_id uuid not null,
 kind varchar(12) not null check (kind in ('CHARGE','PAYMENT','REFUND','ADJUSTMENT')),
 amount numeric(19,4) not null check (amount <> 0),
 ref_type varchar(16), ref_id uuid, reverses_entry_id uuid references office.ledger_entries(id),
 idempotency_key varchar(140) not null, memo varchar(300), created_by uuid, created_at timestamptz not null default now(),
 unique (tenant_id, idempotency_key),
 check ((kind = 'CHARGE' and amount > 0) or (kind in ('PAYMENT','REFUND') and amount < 0) or kind = 'ADJUSTMENT')
);
create index ix_office_ledger_emp on office.ledger_entries(tenant_id, employee_id, created_at);

create function office.ledger_is_append_only() returns trigger language plpgsql as $$
begin raise exception 'office.ledger_entries is append-only'; end $$;
create trigger trg_office_ledger_no_update before update or delete on office.ledger_entries for each row execute function office.ledger_is_append_only();

create table office.payments (
 id uuid primary key, tenant_id uuid not null, employee_id uuid not null, amount numeric(19,4) not null check (amount > 0),
 method varchar(12) not null check (method in ('CASH','TRANSFER','IMMEDIATE')), collected_by uuid, reference varchar(180),
 idempotency_key varchar(120) not null, created_at timestamptz not null default now(),
 unique (tenant_id, idempotency_key)
);
create table office.payment_allocations (
 id uuid primary key, tenant_id uuid not null, payment_id uuid not null references office.payments(id),
 charge_entry_id uuid not null references office.ledger_entries(id), amount numeric(19,4) not null check (amount > 0)
);
create index ix_office_alloc_charge on office.payment_allocations(charge_entry_id);

-- row-level security, same rule as V1600
do $$
declare t text;
begin
 foreach t in array array['settings','locations','categories','products','inventory_transactions','providers','provider_scopes','employee_accounts','orders','order_items','order_events',
   'requests','quotations','request_events','ledger_entries','payments','payment_allocations'] loop
  execute format('alter table office.%I enable row level security', t);
  execute format($p$create policy tenant_isolation on office.%I
    using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)$p$, t);
 end loop;
end $$;
