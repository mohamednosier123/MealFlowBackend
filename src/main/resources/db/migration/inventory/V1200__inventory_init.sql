CREATE SCHEMA IF NOT EXISTS inventory;

CREATE TABLE inventory.stock_items (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    vendor_id uuid NOT NULL,
    menu_item_id uuid NOT NULL,
    sku varchar(100),
    name varchar(200) NOT NULL,
    unit varchar(40) NOT NULL,
    on_hand numeric(19,4) NOT NULL DEFAULT 0 CHECK (on_hand >= 0),
    reserved numeric(19,4) NOT NULL DEFAULT 0 CHECK (reserved >= 0 AND reserved <= on_hand),
    low_stock_threshold numeric(19,4) NOT NULL DEFAULT 0 CHECK (low_stock_threshold >= 0),
    active boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_stock_menu_item UNIQUE (tenant_id, vendor_id, menu_item_id)
);
CREATE INDEX ix_stock_vendor ON inventory.stock_items (tenant_id, vendor_id, name);

CREATE TABLE inventory.stock_movements (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    stock_item_id uuid NOT NULL REFERENCES inventory.stock_items(id),
    movement_type varchar(30) NOT NULL,
    quantity numeric(19,4) NOT NULL,
    balance_after numeric(19,4) NOT NULL CHECK (balance_after >= 0),
    reason varchar(500),
    idempotency_key varchar(120) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_stock_movement_idempotency UNIQUE (tenant_id, idempotency_key)
);
CREATE INDEX ix_stock_movements_history ON inventory.stock_movements (tenant_id, stock_item_id, created_at DESC);

CREATE TABLE inventory.reservations (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    order_id uuid NOT NULL,
    status varchar(20) NOT NULL CHECK (status IN ('RESERVED','COMMITTED','RELEASED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_inventory_reservation_order UNIQUE (tenant_id, order_id)
);
CREATE TABLE inventory.reservation_lines (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    reservation_id uuid NOT NULL REFERENCES inventory.reservations(id),
    stock_item_id uuid NOT NULL REFERENCES inventory.stock_items(id),
    item_name varchar(200) NOT NULL,
    quantity numeric(19,4) NOT NULL CHECK (quantity > 0)
);
CREATE INDEX ix_reservation_lines ON inventory.reservation_lines (tenant_id, reservation_id);
