-- The last arrival time worked out along real roads, kept so the provider is asked rarely, not on every position or every read.
alter table delivery_assignments add column route_eta_minutes int;
alter table delivery_assignments add column route_distance_m int;
alter table delivery_assignments add column route_at timestamptz;
alter table delivery_assignments add column route_lat numeric(10,7);
alter table delivery_assignments add column route_lon numeric(10,7);
