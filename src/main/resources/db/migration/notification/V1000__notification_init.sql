CREATE SCHEMA IF NOT EXISTS notification;

CREATE TABLE notification.notifications (
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL,
    employee_id uuid         NOT NULL,
    type        varchar(40)  NOT NULL,
    title       varchar(200) NOT NULL,
    body        varchar(500) NOT NULL,
    target_type varchar(30),
    target_id   varchar(60),
    is_read     boolean      NOT NULL DEFAULT false,
    created_at  timestamptz  NOT NULL
);
CREATE INDEX ix_notifications_employee ON notification.notifications (tenant_id, employee_id, created_at DESC);

-- A phone registered for push messages. The language decides the wording of every notification for that person.
CREATE TABLE notification.device_tokens (
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL,
    employee_id uuid         NOT NULL,
    token       varchar(400) NOT NULL,
    platform    varchar(20)  NOT NULL,
    language    varchar(5)   NOT NULL DEFAULT 'en',
    updated_at  timestamptz  NOT NULL,
    CONSTRAINT uq_device_token UNIQUE (token)
);
CREATE INDEX ix_device_tokens_employee ON notification.device_tokens (tenant_id, employee_id);
