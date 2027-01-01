-- The buffet speaks the same three words as the office: CASH, CREDIT_WEEK, TAB.
-- The old check constraint is dropped first: it refuses the new names, so renaming the rows has to come after it goes.
alter table public.buffet_reservations drop constraint if exists buffet_reservations_payment_mode;

update buffet_reservations set payment_mode = 'CREDIT_WEEK' where payment_mode = 'CASH_IN_A_WEEK';
update buffet_reservations set payment_mode = 'TAB'         where payment_mode = 'DEFERRED';

-- The database still accepts the old names: a pod running the previous build writes DEFERRED and CASH_IN_A_WEEK while
-- this migration runs. The product writes the new names; the old ones are a door left open for that build.
alter table public.buffet_reservations add constraint buffet_reservations_payment_mode
    check (payment_mode in ('CASH','CREDIT_WEEK','TAB','CASH_IN_A_WEEK','DEFERRED'));
