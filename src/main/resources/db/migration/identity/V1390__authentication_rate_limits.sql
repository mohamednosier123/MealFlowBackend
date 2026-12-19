create table identity.auth_rate_limits (
 rate_key char(64) primary key,
 window_started_at timestamptz not null,
 attempts integer not null default 0,
 blocked_until timestamptz,
 updated_at timestamptz not null default now()
);
create index ix_auth_rate_limits_blocked on identity.auth_rate_limits(blocked_until) where blocked_until is not null;
