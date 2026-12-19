-- Chat of a shared order. System messages (joined, items changed, confirmed, status changed) sit in the same timeline as typed messages.
CREATE TABLE ordering.group_order_messages (
    id             uuid PRIMARY KEY,
    tenant_id      uuid         NOT NULL,
    group_order_id uuid         NOT NULL REFERENCES ordering.group_orders (id),
    kind           varchar(20)  NOT NULL,
    sender_id      uuid,
    text           varchar(500),
    payload        varchar(500),
    status         varchar(20),
    created_at     timestamptz  NOT NULL
);
CREATE INDEX ix_group_messages_order ON ordering.group_order_messages (group_order_id, created_at);
