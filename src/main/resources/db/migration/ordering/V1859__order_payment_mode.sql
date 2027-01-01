-- Cash or deferred belongs to the order, not to the company: the same employee pays cash today and asks for a
-- deferred order tomorrow. The company setting only supplies the starting value.
alter table ordering.orders add column if not exists payment_mode varchar(16) not null default 'DEFERRED';

-- PREPAID is gone from the product: it was a company-wide wallet gate, and no company uses it (checked: the only
-- setting on record is CREDIT). CREDIT is what DEFERRED means now, so the one row is converted, declared here.
alter table ledger.company_payment_settings drop constraint if exists company_payment_settings_mode;
update ledger.company_payment_settings set payment_mode = 'DEFERRED' where payment_mode in ('CREDIT', 'PREPAID');
alter table ledger.company_payment_settings alter column payment_mode set default 'DEFERRED';
alter table ledger.company_payment_settings add constraint company_payment_settings_mode check (payment_mode in ('CASH','DEFERRED'));
