-- The buffet speaks the same three words as the office: CASH, CREDIT_WEEK, TAB. The old names are turned into these
-- before anything is stored, so one meaning has one name in the rows the product reads.
update buffet_reservations set payment_mode = 'CREDIT_WEEK' where payment_mode = 'CASH_IN_A_WEEK';
update buffet_reservations set payment_mode = 'TAB'         where payment_mode = 'DEFERRED';

-- The database still accepts the old names: a pod running the previous build writes DEFERRED and CASH_IN_A_WEEK while
-- this migration runs, and a strict constraint here would fail on a row it wrote a moment ago. The product writes the
-- new names; the old ones are only a door left open for the build that is still going out.
alter table public.buffet_reservations drop constraint if exists buffet_reservations_payment_mode;
alter table public.buffet_reservations add constraint buffet_reservations_payment_mode
    check (payment_mode in ('CASH','CREDIT_WEEK','TAB','CASH_IN_A_WEEK','DEFERRED'));
