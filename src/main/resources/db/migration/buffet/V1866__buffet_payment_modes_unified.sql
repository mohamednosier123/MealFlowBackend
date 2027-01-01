-- The buffet speaks the same three words as the office: CASH, CREDIT_WEEK, TAB. The old names stay accepted at the door
-- and are turned into these before anything is stored, so one meaning has one name in the database.
update buffet_reservations set payment_mode = 'CREDIT_WEEK' where payment_mode = 'CASH_IN_A_WEEK';
update buffet_reservations set payment_mode = 'TAB'         where payment_mode = 'DEFERRED';

alter table public.buffet_reservations drop constraint if exists buffet_reservations_payment_mode;
alter table public.buffet_reservations add constraint buffet_reservations_payment_mode
    check (payment_mode in ('CASH','CREDIT_WEEK','TAB'));
