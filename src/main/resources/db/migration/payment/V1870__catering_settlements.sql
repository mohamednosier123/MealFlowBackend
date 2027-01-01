-- A catering event the company received is a bill from that restaurant, like any other: it lives with the vendor
-- settlements, so the restaurant sees it in its statement and finance pays it the same way, with no commission.
alter table vendor_settlement_orders drop constraint if exists vendor_settlement_orders_source_type_check;
alter table vendor_settlement_orders add constraint vendor_settlement_orders_source_type_check
    check (source_type in ('ORDER','GROUP','GIFT','CATERING'));
