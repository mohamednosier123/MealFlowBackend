-- The language a person reads the app in, remembered even when they have no phone registered right now: a notification
-- for someone whose phone was never registered used to fall back to English, whatever language they actually use.
create table notification.employee_language (
  tenant_id uuid not null, employee_id uuid not null, language varchar(5) not null, updated_at timestamptz not null default now(),
  primary key (tenant_id, employee_id)
);
alter table notification.employee_language enable row level security;
alter table notification.employee_language force row level security;
create policy tenant_isolation on notification.employee_language
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
