create table recurring_orders (
 id uuid primary key, tenant_id uuid not null, employee_id uuid not null, vendor_id uuid not null,
 schedule_kind varchar(20) not null, days_of_week integer[] not null default '{}',
 local_time time not null, order_payload jsonb not null, active boolean not null default true,
 next_run_at timestamptz, last_run_at timestamptz, claimed_until timestamptz, created_at timestamptz not null default now()
);
create index ix_recurring_orders_due on recurring_orders(active, next_run_at) where active=true;
create table team_polls (
 id uuid primary key, tenant_id uuid not null, created_by uuid not null, vendor_id uuid not null,
 title varchar(180) not null, options jsonb not null, closes_at timestamptz not null,
 status varchar(20) not null default 'OPEN', created_at timestamptz not null default now()
);
create table team_poll_votes (
 id uuid primary key, tenant_id uuid not null, poll_id uuid not null references team_polls(id) on delete cascade,
 employee_id uuid not null, option_id varchar(80) not null, created_at timestamptz not null default now(),
 unique(tenant_id, poll_id, employee_id)
);
