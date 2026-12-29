-- office.service_coordinators carries tenant_id like every other table, so it sits behind the same wall:
-- row-level security enabled and enforced, so the coverage check at startup stays green and one company's
-- coordinators are invisible to another.
alter table office.service_coordinators enable row level security;
alter table office.service_coordinators force row level security;
drop policy if exists tenant_isolation on office.service_coordinators;
create policy tenant_isolation on office.service_coordinators
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
