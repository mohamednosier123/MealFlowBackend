-- A buffet operator runs one buffet: the sessions, items and prices of their own vendor, not the company's whole buffet list.
-- The company administrator still creates the account and gives it the role; this table says which buffet is theirs.
create table buffet_operators (
    tenant_id   uuid        not null,
    employee_id uuid        not null,
    vendor_id   uuid        not null,
    created_at  timestamptz not null default now(),
    primary key (tenant_id, employee_id)
);
create index ix_buffet_operators_vendor on buffet_operators (tenant_id, vendor_id);
