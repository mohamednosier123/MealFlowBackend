-- The office boy's week is protected the same way the buffet's is: one late week stops a new one, and an
-- administrator can lift that for a person with the reason on record.
alter table office.provider_credit add column if not exists week_block_waived_at timestamptz;
alter table office.provider_credit add column if not exists week_block_waived_by uuid;
alter table office.provider_credit add column if not exists week_block_waiver_reason varchar(300);
create index if not exists ix_provider_credit_week_block on office.provider_credit(tenant_id, employee_id, status, due_date);
