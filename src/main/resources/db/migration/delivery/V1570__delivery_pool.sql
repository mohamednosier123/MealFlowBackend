-- A ready order is offered to a driver before it belongs to one: the row exists with status OFFERED and an expiry, so
-- a driver who does not answer in a minute costs the order nothing. driver_user_id is therefore nullable: an order in
-- the pool belongs to nobody yet.
alter table delivery_assignments alter column driver_user_id drop not null;
alter table delivery_assignments add column offered_until timestamptz;
alter table delivery_assignments add column last_offered_driver uuid;

create index ix_delivery_pool on delivery_assignments(tenant_id,status,offered_until);
