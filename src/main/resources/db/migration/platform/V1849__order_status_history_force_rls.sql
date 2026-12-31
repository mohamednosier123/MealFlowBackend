-- Enabling row-level security is not enough: without FORCE the table's owner is exempt, and the startup check
-- requires both. Every other tenant table carries FORCE for the same reason.
ALTER TABLE ordering.order_status_history FORCE ROW LEVEL SECURITY;
