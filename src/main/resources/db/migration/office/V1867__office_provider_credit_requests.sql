-- A product the office boy buys outside the catalogue is the same debt as one from it: the employee owes him the same
-- money, in the same place. The row now points at a catalogue order or at a request, never at both.
alter table office.provider_credit alter column order_id drop not null;
alter table office.provider_credit add column if not exists request_id uuid references office.requests(id);
alter table office.provider_credit add column if not exists source varchar(12) not null default 'ORDER';

alter table office.provider_credit drop constraint if exists provider_credit_source_check;
alter table office.provider_credit add constraint provider_credit_source_check check (source in ('ORDER','REQUEST'));

alter table office.provider_credit drop constraint if exists provider_credit_one_source;
alter table office.provider_credit add constraint provider_credit_one_source check ((order_id is null) <> (request_id is null));

create unique index if not exists uq_office_provider_credit_request on office.provider_credit (tenant_id, request_id);
