CREATE SCHEMA IF NOT EXISTS vendor;

CREATE TABLE vendor.vendors (
    id           uuid PRIMARY KEY,
    tenant_id    uuid          NOT NULL,
    name         varchar(200)  NOT NULL,
    type         varchar(20)   NOT NULL,
    description  varchar(500),
    delivery_fee numeric(19,4) NOT NULL DEFAULT 0 CHECK (delivery_fee >= 0),
    active       boolean       NOT NULL DEFAULT true,
    created_at   timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT uq_vendor_name UNIQUE (tenant_id, name)
);

CREATE TABLE vendor.menu_categories (
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL,
    vendor_id  uuid         NOT NULL REFERENCES vendor.vendors (id),
    name       varchar(120) NOT NULL,
    sort_order int          NOT NULL DEFAULT 0,
    CONSTRAINT uq_category_name UNIQUE (vendor_id, name)
);

CREATE TABLE vendor.menu_items (
    id          uuid PRIMARY KEY,
    tenant_id   uuid          NOT NULL,
    vendor_id   uuid          NOT NULL REFERENCES vendor.vendors (id),
    category_id uuid          NOT NULL REFERENCES vendor.menu_categories (id),
    name        varchar(200)  NOT NULL,
    description varchar(500),
    price       numeric(19,4) NOT NULL CHECK (price >= 0),
    available   boolean       NOT NULL DEFAULT true,
    sort_order  int           NOT NULL DEFAULT 0,
    created_at  timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX ix_menu_items_vendor ON vendor.menu_items (tenant_id, vendor_id);
