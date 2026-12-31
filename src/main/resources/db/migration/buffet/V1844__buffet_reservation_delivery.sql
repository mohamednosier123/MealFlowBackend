-- Handing the food over is its own fact: when it happened and who did it. Both stay null until someone delivers,
-- so a reservation that was never handed over cannot be mistaken for one that was.
alter table buffet_reservations add column if not exists delivered_at timestamptz;
alter table buffet_reservations add column if not exists delivered_by uuid;
create index if not exists ix_buffet_reservations_delivered on buffet_reservations(tenant_id, session_id, delivered_at);
