create table payment_intents (
 id uuid primary key, tenant_id uuid not null, employee_id uuid not null, order_id uuid,
 provider varchar(40) not null, provider_reference varchar(180), idempotency_key varchar(120) not null,
 amount numeric(12,2) not null check(amount > 0), currency char(3) not null default 'EGP',
 status varchar(24) not null, checkout_url text, failure_reason varchar(500),
 created_at timestamptz not null default now(), updated_at timestamptz not null default now(),
 unique(tenant_id, idempotency_key)
);
create index ix_payment_intents_tenant_created on payment_intents(tenant_id, created_at desc);
