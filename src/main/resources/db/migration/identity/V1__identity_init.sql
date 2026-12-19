CREATE SCHEMA IF NOT EXISTS identity;

CREATE TABLE identity.users (
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL,
    email         varchar(255) NOT NULL,
    password_hash varchar(100) NOT NULL,
    active        boolean      NOT NULL DEFAULT true,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_email UNIQUE (email)
);
CREATE INDEX ix_users_tenant ON identity.users (tenant_id);

CREATE TABLE identity.user_roles (
    user_id uuid        NOT NULL REFERENCES identity.users (id),
    role    varchar(40) NOT NULL,
    PRIMARY KEY (user_id, role)
);
