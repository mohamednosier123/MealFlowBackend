-- Every table that carries a tenant_id is behind row-level security, including the ones added after V1600
-- (maintenance, provider credit and reimbursements, platform fees, order ratings, vendor managers).
--
-- V1600 left these open by oversight: a new module's table is invisible to the policy list, so the second wall
-- quietly stopped at whatever existed on the day V1600 was written. This migration walks the catalogue instead of a
-- hand-written list, so a table that already existed when it runs cannot be missed, and it FORCEs the policy on the
-- owner too (V1600 only ENABLEd it, which exempts the role that owns the tables, i.e. the application's own role).
--
-- A connection with no tenant (login, schedulers, seeding, migrations) is marked app.bypass_rls = 'on' by
-- RlsDataSourceConfig; everything else is confined to its own tenant in both directions, reading and writing.
DO $$
DECLARE r record;
BEGIN
    FOR r IN
        SELECT n.nspname AS schema_name, c.relname AS table_name
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE c.relkind = 'r'
          AND n.nspname IN ('identity','company','vendor','pricing','ledger','ordering','notification','ai',
                            'inventory','buffet','payment','audit','reporting','delivery','platform','office','maintenance')
          AND EXISTS (SELECT 1 FROM information_schema.columns col
                      WHERE col.table_schema = n.nspname AND col.table_name = c.relname AND col.column_name = 'tenant_id')
    LOOP
        EXECUTE format('ALTER TABLE %I.%I ENABLE ROW LEVEL SECURITY', r.schema_name, r.table_name);
        EXECUTE format('ALTER TABLE %I.%I FORCE ROW LEVEL SECURITY', r.schema_name, r.table_name);
        IF NOT EXISTS (SELECT 1 FROM pg_policies p
                       WHERE p.schemaname = r.schema_name AND p.tablename = r.table_name AND p.policyname = 'tenant_isolation') THEN
            EXECUTE format($f$
                CREATE POLICY tenant_isolation ON %I.%I
                  USING (current_setting('app.bypass_rls', true) = 'on'
                         OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
                  WITH CHECK (current_setting('app.bypass_rls', true) = 'on'
                         OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)$f$,
                r.schema_name, r.table_name);
        END IF;
    END LOOP;
END $$;
