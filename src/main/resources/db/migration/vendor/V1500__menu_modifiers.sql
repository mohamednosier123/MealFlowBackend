-- Menu modifiers: sizes, add-ons and choices. A size is simply a required single-choice group whose options carry a price delta.
CREATE TABLE vendor.modifier_groups (
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL,
    vendor_id   uuid         NOT NULL REFERENCES vendor.vendors (id),
    menu_item_id uuid        NOT NULL REFERENCES vendor.menu_items (id) ON DELETE CASCADE,
    name        varchar(120) NOT NULL,
    multi       boolean      NOT NULL DEFAULT false,
    required    boolean      NOT NULL DEFAULT false,
    min_select  int          NOT NULL DEFAULT 0 CHECK (min_select >= 0),
    max_select  int          NOT NULL DEFAULT 1 CHECK (max_select >= 1),
    sort_order  int          NOT NULL DEFAULT 0,
    CONSTRAINT ck_modifier_group_bounds CHECK (min_select <= max_select),
    CONSTRAINT ck_modifier_single_max CHECK (multi OR max_select = 1)
);
CREATE INDEX ix_modifier_groups_item ON vendor.modifier_groups (tenant_id, menu_item_id);

CREATE TABLE vendor.modifier_options (
    id          uuid PRIMARY KEY,
    tenant_id   uuid          NOT NULL,
    group_id    uuid          NOT NULL REFERENCES vendor.modifier_groups (id) ON DELETE CASCADE,
    name        varchar(120)  NOT NULL,
    price_delta numeric(19,4) NOT NULL DEFAULT 0 CHECK (price_delta >= 0),
    available   boolean       NOT NULL DEFAULT true,
    sort_order  int           NOT NULL DEFAULT 0
);
CREATE INDEX ix_modifier_options_group ON vendor.modifier_options (tenant_id, group_id);

-- What the customer chose is kept on the order line as a readable summary; the line price already includes the deltas.
ALTER TABLE ordering.order_items ADD COLUMN options varchar(500);
