create table delivery_assignments (
 id uuid primary key, tenant_id uuid not null, order_id uuid not null, driver_user_id uuid not null,
 status varchar(24) not null default 'ASSIGNED', estimated_at timestamptz,
 latitude numeric(10,7), longitude numeric(10,7), accuracy_meters double precision,
 last_location_at timestamptz, created_at timestamptz not null default now(), updated_at timestamptz not null default now(),
 unique(tenant_id,order_id)
);
create index ix_delivery_driver_active on delivery_assignments(tenant_id,driver_user_id,status);
create table delivery_location_history (
 id uuid primary key, tenant_id uuid not null, delivery_id uuid not null references delivery_assignments(id) on delete cascade,
 latitude numeric(10,7) not null, longitude numeric(10,7) not null, accuracy_meters double precision,
 recorded_at timestamptz not null default now()
);
create index ix_delivery_location_history on delivery_location_history(tenant_id,delivery_id,recorded_at desc);
