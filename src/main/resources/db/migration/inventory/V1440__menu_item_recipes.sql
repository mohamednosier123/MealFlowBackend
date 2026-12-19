create table inventory.menu_item_recipes (
    id uuid primary key,
    tenant_id uuid not null,
    vendor_id uuid not null,
    menu_item_id uuid not null,
    stock_item_id uuid not null references inventory.stock_items(id),
    quantity_per_menu_item numeric(19,4) not null check (quantity_per_menu_item > 0),
    active boolean not null default true,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint uq_menu_recipe_component unique (tenant_id, menu_item_id, stock_item_id)
);
create index ix_menu_recipe_lookup on inventory.menu_item_recipes(tenant_id, vendor_id, menu_item_id, active);
