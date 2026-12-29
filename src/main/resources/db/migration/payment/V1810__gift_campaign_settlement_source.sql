-- A gift campaign is paid to its supplier through the same vendor settlement the restaurants use: gross is what the company owes,
-- commission is the platform's margin on the supplier side, net is what the supplier receives. It is one more kind of source row.
alter table vendor_settlement_orders drop constraint if exists vendor_settlement_orders_source_type_check;
alter table vendor_settlement_orders add constraint vendor_settlement_orders_source_type_check check (source_type in ('ORDER','GROUP','GIFT'));
