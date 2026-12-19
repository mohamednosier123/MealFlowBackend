CREATE SCHEMA IF NOT EXISTS ordering;

-- Status and payment status are separate columns on purpose. employee_id and vendor_id are references by value.
CREATE TABLE ordering.orders (
    id                    uuid PRIMARY KEY,
    tenant_id             uuid          NOT NULL,
    employee_id           uuid          NOT NULL,
    vendor_id             uuid          NOT NULL,
    vendor_name           varchar(200)  NOT NULL,
    status                varchar(20)   NOT NULL,
    payment_status        varchar(20)   NOT NULL,
    items_total           numeric(19,4) NOT NULL,
    delivery_fee          numeric(19,4) NOT NULL,
    company_subsidy       numeric(19,4) NOT NULL,
    employee_pays         numeric(19,4) NOT NULL,
    note                  varchar(500),
    idempotency_key       varchar(100),
    ledger_transaction_id uuid          NOT NULL,
    version               bigint        NOT NULL DEFAULT 0,
    created_at            timestamptz   NOT NULL,
    CONSTRAINT ck_order_amounts CHECK (items_total >= 0 AND delivery_fee >= 0 AND company_subsidy >= 0 AND employee_pays >= 0)
);
CREATE UNIQUE INDEX uq_orders_idempotency ON ordering.orders (tenant_id, employee_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX ix_orders_employee ON ordering.orders (tenant_id, employee_id, created_at DESC);
CREATE INDEX ix_orders_status ON ordering.orders (tenant_id, status, created_at DESC);

CREATE TABLE ordering.order_items (
    id         uuid PRIMARY KEY,
    order_id   uuid          NOT NULL REFERENCES ordering.orders (id),
    item_id    uuid          NOT NULL,
    name       varchar(200)  NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    quantity   int           NOT NULL CHECK (quantity > 0),
    total      numeric(19,4) NOT NULL
);
CREATE INDEX ix_order_items_order ON ordering.order_items (order_id);
