-- A supplier is settled for what the company owes it, and a workshop is paid for work, not for meals. The two are
-- settled separately: an order settlement stays food only, and a maintenance settlement collects the paid jobs of a
-- workshop in a period. One table, two kinds, so the arithmetic (commission, cash already taken, net) is the same code.

alter table vendor_settlements add column if not exists kind varchar(16) not null default 'ORDERS';
alter table vendor_settlements drop constraint if exists vendor_settlements_kind_check;
alter table vendor_settlements add constraint vendor_settlements_kind_check check (kind in ('ORDERS','MAINTENANCE'));

alter table vendor_settlement_orders alter column source_type type varchar(16);
alter table vendor_settlement_orders drop constraint if exists vendor_settlement_orders_source_type_check;
alter table vendor_settlement_orders add constraint vendor_settlement_orders_source_type_check check (source_type in ('ORDER','GROUP','GIFT','CATERING','MAINTENANCE'));
