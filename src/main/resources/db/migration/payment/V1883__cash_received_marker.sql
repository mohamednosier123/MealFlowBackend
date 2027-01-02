-- Who took the cash for an order, and when. Without it a cancelled order could not tell money taken from money never paid.
alter table public.payment_intents add column cash_received_at timestamptz;
alter table public.payment_intents add column cash_received_by uuid;
