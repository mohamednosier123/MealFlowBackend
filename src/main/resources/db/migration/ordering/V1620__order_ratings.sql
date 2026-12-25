-- One rating per delivered order, written by the person who ordered it.
create table ordering.order_ratings (
    id            uuid primary key,
    tenant_id     uuid not null,
    order_id      uuid not null references ordering.orders(id),
    vendor_id     uuid not null,
    employee_id   uuid not null,
    food_stars    smallint not null check (food_stars between 1 and 5),
    delivery_stars smallint check (delivery_stars between 1 and 5),
    comment       varchar(1000),
    created_at    timestamptz not null default now(),
    constraint ux_order_ratings_order unique (order_id)
);
create index ix_order_ratings_vendor on ordering.order_ratings(tenant_id, vendor_id);
