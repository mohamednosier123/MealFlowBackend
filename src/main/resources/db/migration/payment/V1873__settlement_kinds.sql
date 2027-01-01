-- A settlement pays for one kind of thing, and the kinds are never mixed: the restaurant's meals, the office's supplies,
-- a workshop's repairs, a gift campaign and a catered event. The kind already lives on the settlement; it now has a
-- value per source instead of saying ORDERS for everything, so a supplier's settlements can be read apart by kind.
alter table vendor_settlements drop constraint if exists vendor_settlements_kind_check;
alter table vendor_settlements add constraint vendor_settlements_kind_check
    check (kind in ('ORDERS','SUPPLIES','MAINTENANCE','GIFTS','CATERING'));

alter table vendor_settlement_orders alter column source_type type varchar(16);
alter table vendor_settlement_orders drop constraint if exists vendor_settlement_orders_source_type_check;
alter table vendor_settlement_orders add constraint vendor_settlement_orders_source_type_check
    check (source_type in ('ORDER','GROUP','GIFT','CATERING','MAINTENANCE','SUPPLIES'));

-- The settlements that already exist were written before the kind was set, so a gift campaign and a catered event are
-- sitting there as ORDERS. Read each one's kind from the sources it actually collected; a settlement of orders stays
-- ORDERS, and one with no source rows at all has nothing else to be.
update vendor_settlements s set kind = case
        when exists (select 1 from vendor_settlement_orders o where o.settlement_id = s.id and o.source_type = 'CATERING') then 'CATERING'
        when exists (select 1 from vendor_settlement_orders o where o.settlement_id = s.id and o.source_type = 'GIFT') then 'GIFTS'
        when exists (select 1 from vendor_settlement_orders o where o.settlement_id = s.id and o.source_type = 'MAINTENANCE') then 'MAINTENANCE'
        when exists (select 1 from vendor_settlement_orders o where o.settlement_id = s.id and o.source_type = 'SUPPLIES') then 'SUPPLIES'
        else 'ORDERS' end
 where s.kind is null or s.kind = 'ORDERS';

-- A supplier's screen reads its settlements by kind, and finance reads one kind at a time.
create index if not exists ix_vendor_settlements_kind on vendor_settlements (tenant_id, vendor_id, kind, created_at desc);
