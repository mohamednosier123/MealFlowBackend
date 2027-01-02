-- The cash for an order is collected by the office boy before anybody confirms it, and until now nothing recorded that
-- fact: a cancelled order could not tell "he already has the money" from "he never took it". The office boy marks it
-- himself, and the refund of a cancelled order is only owed when the mark is there.
alter table payment_intents add column if not exists cash_collected_at timestamptz;
alter table payment_intents add column if not exists cash_collected_by uuid;
create index if not exists ix_payment_intents_cash_open
    on payment_intents(tenant_id, created_at desc)
    where provider = 'CASH' and cash_collected_at is null;
