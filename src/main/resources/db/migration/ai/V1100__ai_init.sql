CREATE SCHEMA IF NOT EXISTS ai;

-- Conversation history, kept per person and deletable by them (privacy).
CREATE TABLE ai.messages (
    id          uuid PRIMARY KEY,
    tenant_id   uuid        NOT NULL,
    employee_id uuid        NOT NULL,
    role        varchar(12) NOT NULL,
    text        text        NOT NULL,
    created_at  timestamptz NOT NULL
);
CREATE INDEX ix_ai_messages_employee ON ai.messages (tenant_id, employee_id, created_at DESC);

-- An order the assistant prepared. Nothing is ordered until the person confirms the draft.
CREATE TABLE ai.drafts (
    id          uuid PRIMARY KEY,
    tenant_id   uuid        NOT NULL,
    employee_id uuid        NOT NULL,
    vendor_id   uuid        NOT NULL,
    status      varchar(12) NOT NULL,
    created_at  timestamptz NOT NULL
);
CREATE TABLE ai.draft_lines (
    id       uuid PRIMARY KEY,
    draft_id uuid NOT NULL REFERENCES ai.drafts (id),
    item_id  uuid NOT NULL,
    quantity int  NOT NULL CHECK (quantity > 0)
);

-- "My usual order from this restaurant", taught by the person ("every time from Beshendy: 1 foul, 1 falafel").
CREATE TABLE ai.saved_orders (
    id          uuid PRIMARY KEY,
    tenant_id   uuid        NOT NULL,
    employee_id uuid        NOT NULL,
    vendor_id   uuid        NOT NULL,
    created_at  timestamptz NOT NULL,
    CONSTRAINT uq_saved_order UNIQUE (tenant_id, employee_id, vendor_id)
);
CREATE TABLE ai.saved_order_lines (
    id             uuid PRIMARY KEY,
    saved_order_id uuid NOT NULL REFERENCES ai.saved_orders (id),
    item_id        uuid NOT NULL,
    quantity       int  NOT NULL CHECK (quantity > 0)
);
