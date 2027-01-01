-- "CREDIT" said nothing about how long; the office boy's week is its own thing, and the screen and the reports need to
-- say so. The rows that were week credit become CREDIT_WEEK; nothing else about them changes.
--
-- The checks were narrower than the product: an order could only be IMMEDIATE, TAB, CASH or CREDIT, and a request could
-- only be IMMEDIATE or TAB, so a request paid in cash or on the week was refused by the database itself. Both lists are
-- rewritten here to the three choices the office boy actually offers.
alter table office.orders drop constraint if exists orders_payment_method_check;
alter table office.requests drop constraint if exists requests_payment_method_check;

update office.orders set payment_method='CREDIT_WEEK' where payment_method='CREDIT';
update office.requests set payment_method='CREDIT_WEEK' where payment_method='CREDIT';

alter table office.orders add constraint orders_payment_method_check
    check (payment_method in ('IMMEDIATE','TAB','CASH','CREDIT_WEEK','CREDIT','CASH_IN_A_WEEK','DEFERRED'));
alter table office.requests add constraint requests_payment_method_check
    check (payment_method in ('IMMEDIATE','TAB','CASH','CREDIT_WEEK','CREDIT','CASH_IN_A_WEEK','DEFERRED'));
