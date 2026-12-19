create table audit_log (
 id uuid primary key, tenant_id uuid not null, actor_id uuid, action varchar(120) not null,
 resource_type varchar(120) not null, resource_id varchar(120), details jsonb not null default '{}'::jsonb,
 ip_address varchar(64), created_at timestamptz not null default now()
);
create index ix_audit_tenant_created on audit_log(tenant_id, created_at desc);
