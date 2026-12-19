alter table buffet_items add column stock_item_id uuid references inventory.stock_items(id);
alter table buffet_items add column per_person_quantity numeric(19,4);
alter table buffet_reservations add column inventory_reservation_id uuid references inventory.reservations(id);
create index ix_buffet_reservations_due on buffet_reservations(session_id,status);
