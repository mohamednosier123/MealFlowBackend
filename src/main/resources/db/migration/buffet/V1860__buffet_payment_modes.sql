-- The buffet takes the same three choices a restaurant order takes, and the allowance is independent of them:
-- CASH is paid at the counter now, CASH_IN_A_WEEK is on the person's account with a due date a week out, and
-- DEFERRED is the company paying the buffet and charging the salary. The choice belongs to the reservation,
-- never to the company: the same person pays cash today and asks for a week tomorrow.
alter table buffet_reservations add column if not exists payment_mode varchar(24) not null default 'DEFERRED';
alter table buffet_reservations drop constraint if exists buffet_reservations_payment_mode;
alter table buffet_reservations add constraint buffet_reservations_payment_mode
    check (payment_mode in ('CASH','CASH_IN_A_WEEK','DEFERRED'));

-- When the week is up, and when the cash actually came in. Null on the other two modes, so a reservation that
-- was never collected cannot be read as collected.
alter table buffet_reservations add column if not exists cash_due_at timestamptz;
alter table buffet_reservations add column if not exists cash_collected_at timestamptz;
alter table buffet_reservations add column if not exists cash_collected_by uuid;
alter table buffet_reservations add column if not exists cash_transaction_id uuid;
create index if not exists ix_buffet_reservations_week_cash
    on buffet_reservations(tenant_id, employee_id, payment_mode, cash_collected_at);

-- The block is a protection, not a wall: an administrator can lift it for one outstanding week, with the reason on
-- record. The outstanding reservation carries the waiver, so the next reservation reads it from there.
alter table buffet_reservations add column if not exists week_block_waived_at timestamptz;
alter table buffet_reservations add column if not exists week_block_waived_by uuid;
alter table buffet_reservations add column if not exists week_block_waiver_reason varchar(300);
