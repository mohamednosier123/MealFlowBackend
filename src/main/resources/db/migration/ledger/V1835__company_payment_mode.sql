-- How the company settles an employee's share: on account (credit, the default) or only from money he already has (prepaid).
create table if not exists ledger.company_payment_settings (
    tenant_id    uuid primary key,
    payment_mode varchar(16) not null default 'CREDIT',
    updated_at   timestamptz not null default now(),
    constraint company_payment_settings_mode check (payment_mode in ('CREDIT', 'PREPAID'))
);
