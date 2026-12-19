CREATE SCHEMA IF NOT EXISTS company;

-- A company is the tenant: companies.id == tenant_id everywhere else.
CREATE TABLE company.companies (
    id         uuid PRIMARY KEY,
    name       varchar(200) NOT NULL,
    active     boolean      NOT NULL DEFAULT true,
    created_at timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE company.departments (
    id        uuid PRIMARY KEY,
    tenant_id uuid         NOT NULL,
    name      varchar(120) NOT NULL,
    CONSTRAINT uq_departments_tenant_name UNIQUE (tenant_id, name)
);

-- user_id points into the identity schema by value only: no cross-schema FK.
CREATE TABLE company.employees (
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL,
    user_id       uuid         NOT NULL,
    department_id uuid REFERENCES company.departments (id),
    full_name     varchar(200) NOT NULL,
    email         varchar(255) NOT NULL,
    active        boolean      NOT NULL DEFAULT true,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_employees_tenant_email UNIQUE (tenant_id, email),
    CONSTRAINT uq_employees_user UNIQUE (user_id)
);
CREATE INDEX ix_employees_tenant ON company.employees (tenant_id);
