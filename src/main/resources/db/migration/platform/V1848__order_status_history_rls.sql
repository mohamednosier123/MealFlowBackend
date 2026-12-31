-- Every tenant table is under row-level security, and the application refuses to start when one is not.
ALTER TABLE ordering.order_status_history ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ordering.order_status_history
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
