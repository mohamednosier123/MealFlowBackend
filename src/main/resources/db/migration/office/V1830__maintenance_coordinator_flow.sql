-- The maintenance flow agreed with the client: a service coordinator raises the request with a photo, an administrator
-- approves it, the coordinator assigns a registered vendor and a visit date, that vendor quotes, the administrator
-- approves the price, the vendor does the work with an after photo, the administrator confirms, finance pays.
-- A vendor may decline; the coordinator then reassigns another vendor and the original visit date is kept.
create schema if not exists maintenance;

alter table maintenance.requests drop constraint if exists requests_status_check;
alter table maintenance.requests add constraint requests_status_check check (status in (
    'REQUESTED',      -- raised by an employee or the service coordinator
    'APPROVED',       -- an administrator accepted the request
    'ASSIGNED',       -- the coordinator chose a vendor and a visit date
    'DECLINED',       -- the assigned vendor said no; waiting for another vendor, the visit date stays
    'QUOTED',         -- the vendor sent a price
    'PRICE_APPROVED', -- an administrator accepted the price
    'DONE',           -- the vendor finished and uploaded an after photo
    'CONFIRMED',      -- an administrator confirmed the work
    'PAID',           -- finance recorded the payment
    'REJECTED',
    'CANCELLED'));

alter table maintenance.requests add column if not exists vendor_id uuid references vendor.vendors (id);
alter table maintenance.requests add column if not exists approved_at timestamptz;
alter table maintenance.requests add column if not exists price_approved_at timestamptz;
alter table maintenance.requests add column if not exists assigned_at timestamptz;
alter table maintenance.requests add column if not exists declined_at timestamptz;
alter table maintenance.requests add column if not exists urgency varchar(16) not null default 'NORMAL';
alter table maintenance.requests add constraint requests_urgency_check check (urgency in ('LOW','NORMAL','URGENT'));
create index if not exists ix_maintenance_vendor on maintenance.requests (tenant_id, vendor_id, status);

-- Which employee coordinates which service. One person may coordinate several; a company may have none, and then the
-- administrator does the coordinator's steps himself.
create table if not exists office.service_coordinators (
    tenant_id   uuid not null,
    employee_id uuid not null,
    service     varchar(16) not null check (service in ('MAINTENANCE','GIFTS','CLEANING','PANTRY')),
    created_at  timestamptz not null default now(),
    primary key (tenant_id, employee_id, service)
);
create index if not exists ix_service_coordinators_service on office.service_coordinators (tenant_id, service);
