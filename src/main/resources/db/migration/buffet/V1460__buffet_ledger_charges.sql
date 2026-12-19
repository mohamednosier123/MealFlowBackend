ALTER TABLE buffet_reservations
    ADD COLUMN charge_amount numeric(12,2) NOT NULL DEFAULT 0 CHECK (charge_amount >= 0),
    ADD COLUMN charge_transaction_id uuid;
CREATE INDEX ix_buffet_reservations_charge_tx ON buffet_reservations(tenant_id, charge_transaction_id);
