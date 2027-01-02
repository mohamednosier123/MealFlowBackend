-- Money the office boy collected into his own pocket comes back out of that same pocket when the thing he collected it
-- for never happened. The row is not deleted and not reopened: it says it was paid, then refunded, by whom and why, so
-- the employee's statement and the office boy's account both tell the same story.
alter table office.provider_credit drop constraint if exists provider_credit_status_check;
alter table office.provider_credit add constraint provider_credit_status_check check (status in ('DUE','PAID','REFUNDED'));

alter table office.provider_credit add column if not exists refunded_at timestamptz;
alter table office.provider_credit add column if not exists refunded_by uuid;
alter table office.provider_credit add column if not exists refund_reason varchar(300);

create index if not exists ix_office_provider_credit_refunded on office.provider_credit(tenant_id, provider_employee_id, refunded_at desc);
