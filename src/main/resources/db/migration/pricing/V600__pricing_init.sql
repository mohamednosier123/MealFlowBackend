CREATE SCHEMA IF NOT EXISTS pricing;

CREATE TABLE pricing.subsidy_policies (
    id                  uuid PRIMARY KEY,
    tenant_id           uuid          NOT NULL,
    name                varchar(200)  NOT NULL,
    scope               varchar(20)   NOT NULL,
    scope_ref           varchar(100),
    kind                varchar(30)   NOT NULL,
    policy_value        numeric(19,4) NOT NULL,
    currency            varchar(3)    NOT NULL DEFAULT 'EGP',
    max_per_order       numeric(19,4),
    service_type        varchar(30),
    effective_from      timestamptz,
    effective_to        timestamptz,
    days                varchar(60)   NOT NULL DEFAULT '',
    time_from           time,
    time_to             time,
    min_order_value     numeric(19,4),
    block_when_exceeded boolean       NOT NULL DEFAULT false,
    active              boolean       NOT NULL DEFAULT true,
    created_at          timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT ck_policy_scope_ref CHECK (scope = 'COMPANY' OR scope_ref IS NOT NULL),
    CONSTRAINT ck_policy_value CHECK (policy_value > 0)
);
CREATE INDEX ix_subsidy_policies_tenant ON pricing.subsidy_policies (tenant_id, active);
