-- One vocabulary for every internal payment: CASH, CREDIT_WEEK, TAB. IMMEDIATE was the same thing as CASH under a
-- second name, and DEFERRED was TAB, so two names for one meaning is what made the screen read the wrong field.
update office.orders set payment_method = 'CASH'        where payment_method = 'IMMEDIATE';
update office.orders set payment_method = 'CREDIT_WEEK' where payment_method in ('CASH_IN_A_WEEK','CREDIT');
update office.orders set payment_method = 'TAB'         where payment_method = 'DEFERRED';

update office.requests set payment_method = 'CASH'        where payment_method = 'IMMEDIATE';
update office.requests set payment_method = 'CREDIT_WEEK' where payment_method in ('CASH_IN_A_WEEK','CREDIT');
update office.requests set payment_method = 'TAB'         where payment_method = 'DEFERRED';

alter table office.orders drop constraint if exists orders_payment_method_check;
alter table office.orders add constraint orders_payment_method_check check (payment_method in ('CASH','CREDIT_WEEK','TAB'));

alter table office.requests drop constraint if exists requests_payment_method_check;
alter table office.requests add constraint requests_payment_method_check check (payment_method in ('CASH','CREDIT_WEEK','TAB'));

-- The office boy buying from an outside vendor is a different payment from the employee paying the office boy: he pays
-- the vendor cash now, or the company pays the vendor later. Nothing on credit with a week in between.
alter table office.requests add column if not exists purchase_payment_method varchar(16);
alter table office.requests drop constraint if exists requests_purchase_payment_method_check;
alter table office.requests add constraint requests_purchase_payment_method_check
    check (purchase_payment_method is null or purchase_payment_method in ('CASH','DEFERRED'));
