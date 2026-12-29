-- Gifts and occasions: a company admin raises one campaign per occasion (Ramadan, Eid, Sham El-Nessim, a birthday) with one item,
-- a quantity, a delivery date and who receives it. One supplier quotes a price; the admin approves that exact quote; the office boy
-- receives the goods and records who got what. The company pays the approved total, and the platform's margin comes off the
-- supplier side (gross -> commission -> net payable), settled through the same vendor settlement the finance team already uses.
create schema if not exists gifts;

create table gifts.campaigns (
 id uuid primary key,
 tenant_id uuid not null,
 occasion varchar(20) not null check (occasion in ('RAMADAN','EID','SHAM_EL_NESSIM','BIRTHDAY','OTHER')),
 occasion_label varchar(120),
 item_name varchar(160) not null,
 item_description varchar(800),
 image_url varchar(500),
 quantity_per_recipient int not null default 1 check (quantity_per_recipient between 1 and 100),
 delivery_date date not null,
 recipient_scope varchar(12) not null check (recipient_scope in ('ALL','DEPARTMENT','LIST')),
 department_id uuid,
 recipient_count int not null default 0 check (recipient_count >= 0),
 status varchar(20) not null check (status in ('DRAFT','QUOTED','APPROVED','RECEIVED','COMPLETED','CANCELLED')),
 supplier_vendor_id uuid,
 approved_quote_id uuid,
 approved_total numeric(19,4) check (approved_total is null or approved_total >= 0),
 margin_rate numeric(5,4) check (margin_rate is null or margin_rate between 0 and 1),
 margin_amount numeric(19,4) check (margin_amount is null or margin_amount >= 0),
 supplier_net numeric(19,4) check (supplier_net is null or supplier_net >= 0),
 settlement_id uuid,
 reminder_lead_days int not null default 7 check (reminder_lead_days between 0 and 120),
 reminder_due_at timestamptz,
 reminder_sent_at timestamptz,
 created_by uuid not null,
 created_at timestamptz not null default now(),
 updated_at timestamptz not null default now(),
 approved_at timestamptz, received_at timestamptz, completed_at timestamptz, cancelled_at timestamptz, cancel_reason varchar(300),
 idempotency_key varchar(120),
 unique (tenant_id, idempotency_key)
);
create index ix_gifts_campaigns on gifts.campaigns(tenant_id, delivery_date desc);
create index ix_gifts_campaigns_status on gifts.campaigns(tenant_id, status);
-- the reminder job looks for campaigns whose reminder is due and has not gone out yet
create index ix_gifts_reminders on gifts.campaigns(reminder_due_at) where reminder_sent_at is null;

-- Who receives what, fixed at the moment the campaign is created: a later department move must not silently change who got a gift.
create table gifts.campaign_recipients (
 campaign_id uuid not null references gifts.campaigns(id) on delete cascade,
 tenant_id uuid not null,
 employee_id uuid not null,
 quantity int not null check (quantity > 0),
 handed_out_at timestamptz, handed_out_by uuid, note varchar(300),
 primary key (campaign_id, employee_id)
);
create index ix_gifts_recipients_employee on gifts.campaign_recipients(tenant_id, employee_id);
create index ix_gifts_recipients_open on gifts.campaign_recipients(campaign_id) where handed_out_at is null;

-- Every price the supplier offered. The admin approves one specific quote; a new quote supersedes the open one, so the approved
-- amount can never quietly become a different amount.
create table gifts.quotes (
 id uuid primary key,
 tenant_id uuid not null,
 campaign_id uuid not null references gifts.campaigns(id) on delete cascade,
 version int not null,
 supplier_vendor_id uuid not null references vendor.vendors(id),
 supplier_name varchar(200) not null,
 unit_price numeric(19,4) not null check (unit_price >= 0),
 total numeric(19,4) not null check (total >= 0),
 promised_date date not null,
 note varchar(300),
 status varchar(12) not null check (status in ('PROPOSED','APPROVED','DECLINED','SUPERSEDED')),
 proposed_by uuid, proposed_at timestamptz not null default now(), decided_by uuid, decided_at timestamptz,
 unique (campaign_id, version)
);
create index ix_gifts_quotes_campaign on gifts.quotes(campaign_id, version desc);

create table gifts.campaign_events (
 id uuid primary key,
 tenant_id uuid not null,
 campaign_id uuid not null references gifts.campaigns(id) on delete cascade,
 from_status varchar(20), to_status varchar(20) not null, by_user uuid, note varchar(300), at timestamptz not null default now()
);
create index ix_gifts_events on gifts.campaign_events(campaign_id, at);

-- Row-level security, the same rule as every other tenant table (see platform/V1600).
do $$
declare t text;
begin
 foreach t in array array['campaigns','campaign_recipients','quotes','campaign_events'] loop
  execute format('alter table gifts.%I enable row level security', t);
  execute format($p$create policy tenant_isolation on gifts.%I
    using (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (current_setting('app.bypass_rls', true) = 'on' or tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)$p$, t);
 end loop;
end $$;
