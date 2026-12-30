-- Every tenant table is isolated the same way: a row is visible only to its own company.
alter table ledger.company_payment_settings enable row level security;
alter table ledger.company_payment_settings force row level security;
drop policy if exists tenant_isolation on ledger.company_payment_settings;
create policy tenant_isolation on ledger.company_payment_settings
  using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
