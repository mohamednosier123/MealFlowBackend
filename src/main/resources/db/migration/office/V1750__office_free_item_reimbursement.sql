-- A free item must never cost the office boy: what he paid to source it is owed to him by the company,
-- recorded when the item is handed over, and settled by the administrator from the same screen he settles the tab.
create table office.provider_reimbursements (
    id uuid primary key,
    tenant_id uuid not null,
    provider_employee_id uuid not null,
    request_id uuid references office.requests(id),
    amount numeric(19,4) not null check (amount >= 0),
    status varchar(12) not null check (status in ('DUE','SETTLED')),
    created_at timestamptz not null default now(),
    settled_at timestamptz,
    settled_by uuid,
    unique (tenant_id, request_id)
);
create index ix_office_reimbursements_provider on office.provider_reimbursements(tenant_id, provider_employee_id, status);
