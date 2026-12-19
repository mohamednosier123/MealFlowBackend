create table buffet_sessions (
 id uuid primary key, tenant_id uuid not null, vendor_id uuid not null,
 name varchar(160) not null, description varchar(1000), starts_at timestamptz not null,
 ends_at timestamptz not null, capacity integer not null check (capacity > 0),
 status varchar(24) not null default 'OPEN', created_at timestamptz not null default now(),
 updated_at timestamptz not null default now(),
 check (ends_at > starts_at)
);
create index ix_buffet_sessions_tenant_start on buffet_sessions(tenant_id, starts_at desc);
create table buffet_items (
 id uuid primary key, tenant_id uuid not null, session_id uuid not null references buffet_sessions(id) on delete cascade,
 name varchar(160) not null, description varchar(1000), price numeric(12,2) not null check (price >= 0),
 quantity integer not null check (quantity >= 0), active boolean not null default true
);
create index ix_buffet_items_session on buffet_items(tenant_id, session_id);
create table buffet_reservations (
 id uuid primary key, tenant_id uuid not null, session_id uuid not null references buffet_sessions(id),
 employee_id uuid not null, head_count integer not null check (head_count > 0),
 status varchar(24) not null default 'CONFIRMED', idempotency_key varchar(120) not null,
 created_at timestamptz not null default now(), unique(tenant_id, idempotency_key)
);
create index ix_buffet_reservations_session on buffet_reservations(tenant_id, session_id, status);
