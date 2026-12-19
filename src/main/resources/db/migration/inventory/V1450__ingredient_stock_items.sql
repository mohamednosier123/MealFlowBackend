alter table inventory.stock_items alter column menu_item_id drop not null;
alter table inventory.stock_items drop constraint if exists uq_stock_menu_item;
create unique index uq_stock_menu_item_when_linked
    on inventory.stock_items(tenant_id, vendor_id, menu_item_id)
    where menu_item_id is not null;
create index ix_stock_ingredient_lookup
    on inventory.stock_items(tenant_id, vendor_id, name)
    where menu_item_id is null and active=true;
