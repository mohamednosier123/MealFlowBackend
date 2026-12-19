-- Calls an employee makes to the vendor about an order, by normal phone (the app only dials) or through the app (a call room the vendor joins).
CREATE TABLE ordering.order_calls (
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL,
    target_kind varchar(10)  NOT NULL,          -- ORDER or GROUP
    target_id   uuid         NOT NULL,
    vendor_id   uuid         NOT NULL,
    vendor_name varchar(200) NOT NULL,
    caller_id   uuid         NOT NULL,
    channel     varchar(10)  NOT NULL,          -- PHONE or APP
    status      varchar(12)  NOT NULL,          -- DIALED, RINGING, ANSWERED, ENDED
    room_url    varchar(300),
    outcome     varchar(20),                    -- what the person reports the vendor said, analysed by the assistant
    eta_minutes int,
    note        varchar(1000),
    created_at  timestamptz  NOT NULL,
    answered_at timestamptz,
    ended_at    timestamptz
);
CREATE INDEX ix_order_calls_target ON ordering.order_calls (tenant_id, target_kind, target_id, created_at DESC);
