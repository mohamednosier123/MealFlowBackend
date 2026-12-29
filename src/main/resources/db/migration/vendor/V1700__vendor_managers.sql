-- Which vendor a vendor manager runs. Until now VENDOR_MANAGER was a tenant-wide role, so a vendor manager could read
-- every order in the company. This is the link that lets the server scope them to their own restaurant.
create table vendor.vendor_managers (
    tenant_id   uuid not null,
    employee_id uuid not null,
    vendor_id   uuid not null references vendor.vendors (id),
    created_at  timestamptz not null default now(),
    primary key (tenant_id, employee_id, vendor_id)
);
create index ix_vendor_managers_employee on vendor.vendor_managers (tenant_id, employee_id);
