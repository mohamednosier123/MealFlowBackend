-- Vendor settlements: what the company owes each restaurant for delivered orders in a period, minus the platform commission.
-- An order (individual or shared) can be part of exactly one live settlement.
create table vendor_settlements (
 id uuid primary key, tenant_id uuid not null, vendor_id uuid not null, vendor_name varchar(200) not null,
 period_start date not null, period_end date not null,
 gross_amount numeric(19,4) not null check (gross_amount >= 0),
 commission_rate numeric(6,4) not null check (commission_rate >= 0 and commission_rate <= 0.5),
 commission_amount numeric(19,4) not null check (commission_amount >= 0),
 net_amount numeric(19,4) not null check (net_amount >= 0),
 order_count int not null check (order_count > 0),
 status varchar(16) not null check (status in ('DRAFT','APPROVED','PAID','VOID')),
 payout_reference varchar(180), void_reason varchar(500),
 created_by uuid not null, created_at timestamptz not null default now(),
 approved_by uuid, approved_at timestamptz, paid_by uuid, paid_at timestamptz, voided_by uuid, voided_at timestamptz,
 check (period_end >= period_start)
);
create index ix_vendor_settlements_tenant on vendor_settlements(tenant_id, created_at desc);
create index ix_vendor_settlements_vendor on vendor_settlements(tenant_id, vendor_id, period_start);

create table vendor_settlement_orders (
 settlement_id uuid not null references vendor_settlements(id) on delete cascade,
 source_type varchar(8) not null check (source_type in ('ORDER','GROUP')),
 source_id uuid not null, amount numeric(19,4) not null check (amount >= 0),
 primary key (settlement_id, source_type, source_id),
 constraint uq_settled_source unique (source_type, source_id)
);
