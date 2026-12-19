CREATE SCHEMA IF NOT EXISTS ledger;

CREATE TABLE ledger.ledger_transactions (
    id                      uuid PRIMARY KEY,
    tenant_id               uuid         NOT NULL,
    type                    varchar(30)  NOT NULL,
    idempotency_key         varchar(100) NOT NULL,
    order_id                uuid,
    actor_id                uuid,
    reverses_transaction_id uuid REFERENCES ledger.ledger_transactions (id),
    created_at              timestamptz  NOT NULL,
    CONSTRAINT uq_ledger_tx_idempotency UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT uq_ledger_tx_reversal UNIQUE (reverses_transaction_id)   -- a transaction can be reversed only once
);

CREATE TABLE ledger.ledger_entries (
    id               uuid PRIMARY KEY,
    tenant_id        uuid          NOT NULL,
    transaction_id   uuid          NOT NULL REFERENCES ledger.ledger_transactions (id),
    transaction_type varchar(30)   NOT NULL,
    account          varchar(30)   NOT NULL,
    employee_id      uuid,
    order_id         uuid,
    amount           numeric(19,4) NOT NULL,
    currency         varchar(3)    NOT NULL,
    memo             varchar(200),
    created_at       timestamptz   NOT NULL
);
CREATE INDEX ix_ledger_entries_employee ON ledger.ledger_entries (tenant_id, employee_id, account, created_at DESC);
CREATE INDEX ix_ledger_entries_tx ON ledger.ledger_entries (transaction_id);
CREATE INDEX ix_ledger_entries_order ON ledger.ledger_entries (tenant_id, order_id);

-- Append-only: no update, no delete, whatever role the application uses.
CREATE FUNCTION ledger.prevent_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'Ledger rows are immutable; post a reversing transaction instead';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_ledger_tx_immutable BEFORE UPDATE OR DELETE ON ledger.ledger_transactions
    FOR EACH ROW EXECUTE FUNCTION ledger.prevent_mutation();
CREATE TRIGGER trg_ledger_entries_immutable BEFORE UPDATE OR DELETE ON ledger.ledger_entries
    FOR EACH ROW EXECUTE FUNCTION ledger.prevent_mutation();

-- Every transaction must balance to zero at commit time (deferred so its rows can be inserted one by one).
CREATE FUNCTION ledger.check_transaction_balanced() RETURNS trigger AS $$
DECLARE
    total numeric;
BEGIN
    SELECT COALESCE(SUM(amount), 0) INTO total FROM ledger.ledger_entries WHERE transaction_id = NEW.transaction_id;
    IF total <> 0 THEN
        RAISE EXCEPTION 'Ledger transaction % is not balanced (sum = %)', NEW.transaction_id, total;
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_ledger_balanced AFTER INSERT ON ledger.ledger_entries
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ledger.check_transaction_balanced();

CREATE TABLE ledger.employee_allowances (
    id             uuid PRIMARY KEY,
    tenant_id      uuid        NOT NULL,
    employee_id    uuid,                       -- null = company default
    monthly_amount numeric(19,4),
    daily_amount   numeric(19,4),
    per_order_cap  numeric(19,4),
    currency       varchar(3)  NOT NULL DEFAULT 'EGP',
    updated_at     timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_allowance_company ON ledger.employee_allowances (tenant_id) WHERE employee_id IS NULL;
CREATE UNIQUE INDEX uq_allowance_employee ON ledger.employee_allowances (tenant_id, employee_id) WHERE employee_id IS NOT NULL;
