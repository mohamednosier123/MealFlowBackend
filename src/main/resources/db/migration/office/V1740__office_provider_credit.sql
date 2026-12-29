-- The employee can owe the office boy directly, not only the company tab: cash at the door, or credit with a due date.
alter table office.orders drop constraint if exists orders_payment_method_check;
alter table office.orders add constraint orders_payment_method_check check (payment_method in ('IMMEDIATE','TAB','CASH','CREDIT'));
alter table office.orders add column due_date date;
alter table office.orders add column provider_credit_id uuid;

-- Which terms the administrator allows.
alter table office.settings add column allow_cash_to_provider boolean not null default true;
alter table office.settings add column allow_credit_week boolean not null default true;
alter table office.settings add column allow_credit_month boolean not null default false;

-- What an employee owes the office boy, kept apart from what he owes the company.
create table office.provider_credit (
    id uuid primary key,
    tenant_id uuid not null,
    employee_id uuid not null,
    provider_employee_id uuid not null,
    order_id uuid not null references office.orders(id),
    amount numeric(19,4) not null check (amount >= 0),
    due_date date not null,
    status varchar(12) not null check (status in ('DUE','PAID')),
    paid_at timestamptz,
    recorded_by uuid,
    created_at timestamptz not null default now(),
    unique (tenant_id, order_id)
);
create index ix_office_provider_credit_employee on office.provider_credit(tenant_id, employee_id, status);
create index ix_office_provider_credit_provider on office.provider_credit(tenant_id, provider_employee_id, status, due_date);
