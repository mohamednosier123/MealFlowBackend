create table notification_preferences (
 id uuid primary key, tenant_id uuid not null, employee_id uuid not null,
 category varchar(50) not null, push_enabled boolean not null default true,
 in_app_enabled boolean not null default true, updated_at timestamptz not null default now(),
 unique(tenant_id,employee_id,category)
);
create index ix_notification_preferences_employee on notification_preferences(tenant_id,employee_id);
