-- PostgreSQL row-level security: a second wall behind the tenant checks in the application code.
-- A row is visible and writable only when its tenant_id equals the connection's app.tenant_id setting, or when app.bypass_rls = 'on'
-- (login, schedulers, migrations: work that has no single tenant).
--
-- ENABLE (not FORCE) is used here so existing installations keep working: the table owner is exempt until you run
-- ops/rls/enforce.sql. The application sets both settings on every connection when app.rls.enabled=true (see RlsDataSourceConfig).

ALTER TABLE ai.messages ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ai.messages
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE ai.drafts ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ai.drafts
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE ai.saved_orders ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ai.saved_orders
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE audit_log ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON audit_log
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE buffet_sessions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON buffet_sessions
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE buffet_items ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON buffet_items
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE buffet_reservations ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON buffet_reservations
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE buffet_reservation_items ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON buffet_reservation_items
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE company.departments ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON company.departments
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE company.employees ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON company.employees
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE delivery_assignments ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON delivery_assignments
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE delivery_location_history ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON delivery_location_history
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE identity.refresh_tokens ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON identity.refresh_tokens
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE identity.users ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON identity.users
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE inventory.stock_items ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON inventory.stock_items
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE inventory.stock_movements ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON inventory.stock_movements
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE inventory.reservations ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON inventory.reservations
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE inventory.reservation_lines ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON inventory.reservation_lines
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE inventory.menu_item_recipes ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON inventory.menu_item_recipes
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE ledger.ledger_transactions ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ledger.ledger_transactions
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE ledger.ledger_entries ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ledger.ledger_entries
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE ledger.employee_allowances ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ledger.employee_allowances
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE notification.notifications ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON notification.notifications
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE notification.device_tokens ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON notification.device_tokens
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE notification_preferences ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON notification_preferences
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE notification_push_outbox ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON notification_push_outbox
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE ordering.orders ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ordering.orders
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE ordering.group_orders ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ordering.group_orders
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE ordering.group_order_messages ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ordering.group_order_messages
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE ordering.order_calls ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON ordering.order_calls
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE payment_intents ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payment_intents
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE vendor_settlements ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON vendor_settlements
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE pricing.subsidy_policies ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON pricing.subsidy_policies
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE recurring_orders ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON recurring_orders
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE team_polls ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON team_polls
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE team_poll_votes ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON team_poll_votes
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE vendor.menu_item_nutrition ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON vendor.menu_item_nutrition
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE company.employee_food_preferences ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON company.employee_food_preferences
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE vendor.modifier_groups ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON vendor.modifier_groups
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE vendor.modifier_options ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON vendor.modifier_options
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE vendor.vendors ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON vendor.vendors
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE vendor.menu_categories ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON vendor.menu_categories
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE vendor.menu_items ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON vendor.menu_items
  USING (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (current_setting('app.bypass_rls', true) = 'on' OR tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
