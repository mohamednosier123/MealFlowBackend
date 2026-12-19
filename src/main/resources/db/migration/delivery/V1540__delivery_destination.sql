-- Where the company receives deliveries (its office). Used to estimate how far away a driver is.
create table delivery_destinations (
 tenant_id uuid primary key,
 latitude numeric(10,7) not null check (latitude between -90 and 90),
 longitude numeric(10,7) not null check (longitude between -180 and 180),
 label varchar(200),
 updated_at timestamptz not null default now()
);
