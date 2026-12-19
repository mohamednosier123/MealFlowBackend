-- A shared order: several employees choose items from one vendor and the vendor receives a single consolidated order.
CREATE TABLE ordering.group_orders (
    id                    uuid PRIMARY KEY,
    tenant_id             uuid          NOT NULL,
    organizer_id          uuid          NOT NULL,
    vendor_id             uuid          NOT NULL,
    vendor_name           varchar(200)  NOT NULL,
    title                 varchar(200)  NOT NULL,
    share_code            varchar(12)   NOT NULL,
    status                varchar(20)   NOT NULL,
    delivery_fee          numeric(19,4) NOT NULL CHECK (delivery_fee >= 0),
    charge_version        int           NOT NULL DEFAULT 0,
    ledger_transaction_id uuid,
    created_at            timestamptz   NOT NULL,
    confirmed_at          timestamptz,
    confirmed_by          uuid,
    version               bigint        NOT NULL DEFAULT 0,
    CONSTRAINT uq_group_share_code UNIQUE (tenant_id, share_code)
);
CREATE INDEX ix_group_orders_status ON ordering.group_orders (tenant_id, status, created_at DESC);

CREATE TABLE ordering.group_order_members (
    id             uuid PRIMARY KEY,
    group_order_id uuid        NOT NULL REFERENCES ordering.group_orders (id),
    employee_id    uuid        NOT NULL,
    joined_at      timestamptz NOT NULL,
    CONSTRAINT uq_group_member UNIQUE (group_order_id, employee_id)
);
CREATE INDEX ix_group_members_employee ON ordering.group_order_members (employee_id);

CREATE TABLE ordering.group_order_lines (
    id             uuid PRIMARY KEY,
    group_order_id uuid          NOT NULL REFERENCES ordering.group_orders (id),
    employee_id    uuid          NOT NULL,
    item_id        uuid          NOT NULL,
    category_id    uuid          NOT NULL,
    name           varchar(200)  NOT NULL,
    unit_price     numeric(19,4) NOT NULL,
    quantity       int           NOT NULL CHECK (quantity > 0),
    CONSTRAINT uq_group_line UNIQUE (group_order_id, employee_id, item_id)
);

-- The latest computed split; the ledger holds the authoritative charges.
CREATE TABLE ordering.group_order_shares (
    id              uuid PRIMARY KEY,
    group_order_id  uuid          NOT NULL REFERENCES ordering.group_orders (id),
    employee_id     uuid          NOT NULL,
    items_total     numeric(19,4) NOT NULL,
    delivery        numeric(19,4) NOT NULL,
    company_subsidy numeric(19,4) NOT NULL,
    employee_pays   numeric(19,4) NOT NULL,
    CONSTRAINT uq_group_share UNIQUE (group_order_id, employee_id)
);
