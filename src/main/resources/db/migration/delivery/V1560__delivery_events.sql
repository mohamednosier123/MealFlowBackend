-- What happened to a delivery and when: assigned, picked up, on the way, arrived, delivered or failed. Shown to the employee as a timeline.
create table delivery_events (
 id uuid primary key, tenant_id uuid not null,
 delivery_id uuid not null references delivery_assignments(id) on delete cascade,
 status varchar(24) not null, at timestamptz not null default now(), by_user uuid
);
create index ix_delivery_events on delivery_events(tenant_id, delivery_id, at);

-- deliveries that already exist get the events we can know: when they were assigned and where they stand now
insert into delivery_events(id, tenant_id, delivery_id, status, at)
select gen_random_uuid(), tenant_id, id, 'ASSIGNED', created_at from delivery_assignments;
insert into delivery_events(id, tenant_id, delivery_id, status, at)
select gen_random_uuid(), tenant_id, id, status, updated_at from delivery_assignments where status <> 'ASSIGNED';
