-- Maintenance is procurement, not HR: the company asks a tradesman, approves a price, the visit happens, an office boy
-- confirms it with a photo, and the vendor is paid. Admin only; no employee ever sees it.
create schema if not exists maintenance;

create table maintenance.requests (
    id uuid primary key,
    tenant_id uuid not null,
    title varchar(160) not null,
    description varchar(800),
    photo_url varchar(500),
    location_id uuid references office.locations(id),
    location_note varchar(300),
    vendor_name varchar(160),
    status varchar(16) not null check (status in ('REQUESTED','QUOTED','APPROVED','SCHEDULED','DONE','CONFIRMED','PAID','REJECTED','CANCELLED')),
    quote_amount numeric(19,4) check (quote_amount is null or quote_amount >= 0),
    quote_note varchar(300),
    scheduled_at timestamptz,
    completed_at timestamptz,
    completion_photo_url varchar(500),
    paid_at timestamptz,
    reject_reason varchar(300),
    created_by uuid,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);
create index ix_maintenance_status on maintenance.requests(tenant_id, status, created_at desc);

create table maintenance.events (
    id uuid primary key,
    tenant_id uuid not null,
    request_id uuid not null references maintenance.requests(id) on delete cascade,
    from_status varchar(16),
    to_status varchar(16) not null,
    by_user uuid,
    note varchar(300),
    at timestamptz not null default now()
);
create index ix_maintenance_events on maintenance.events(request_id, at);
