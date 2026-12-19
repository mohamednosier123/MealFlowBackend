CREATE TABLE buffet_reservation_items (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    reservation_id uuid NOT NULL REFERENCES buffet_reservations(id) ON DELETE CASCADE,
    buffet_item_id uuid NOT NULL REFERENCES buffet_items(id),
    quantity integer NOT NULL CHECK (quantity > 0),
    UNIQUE (tenant_id, reservation_id, buffet_item_id)
);
CREATE INDEX ix_buffet_reservation_items_reservation ON buffet_reservation_items(tenant_id, reservation_id);
