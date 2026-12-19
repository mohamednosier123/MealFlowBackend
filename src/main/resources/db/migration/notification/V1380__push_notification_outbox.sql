create table notification_push_outbox (
 id uuid primary key, tenant_id uuid not null, employee_id uuid not null,
 title varchar(240) not null, body varchar(1000) not null, data jsonb not null,
 status varchar(20) not null default 'PENDING', attempts integer not null default 0,
 available_at timestamptz not null default now(), claimed_at timestamptz,
 sent_at timestamptz, last_error varchar(1000), created_at timestamptz not null default now()
);
create index ix_push_outbox_pending on notification_push_outbox(status,available_at) where status in ('PENDING','PROCESSING');
