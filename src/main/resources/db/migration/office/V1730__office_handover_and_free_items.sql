-- Free or paid, per product: a free item is covered by the company and never reaches the employee's tab.
alter table office.products add column free boolean not null default false;

-- Proof of handover: the photo the office boy takes at the door, and the cash he actually collected.
alter table office.orders add column delivery_photo_url varchar(500);
alter table office.orders add column collected_amount numeric(19,4);
alter table office.orders add column collected_at timestamptz;

-- The line keeps what was true when it was ordered, so a later price or free/paid change never rewrites history.
alter table office.order_items add column free boolean not null default false;

-- A request waiting for the employee's approval needs a deadline, and a way out when nobody answers.
alter table office.settings add column expected_prep_minutes int not null default 60;
alter table office.requests add column expected_minutes int;
alter table office.requests add column expected_at timestamptz;
alter table office.requests add column free boolean not null default false;
create index ix_office_requests_open on office.requests(tenant_id, status, expected_at);
