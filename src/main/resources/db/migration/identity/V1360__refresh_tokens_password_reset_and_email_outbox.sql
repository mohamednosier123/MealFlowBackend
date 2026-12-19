create table identity.refresh_tokens (
 id uuid primary key,
 user_id uuid not null references identity.users(id) on delete cascade,
 tenant_id uuid not null,
 token_hash char(64) not null unique,
 expires_at timestamptz not null,
 revoked_at timestamptz,
 replaced_by uuid,
 created_at timestamptz not null default now()
);
create index ix_refresh_tokens_user on identity.refresh_tokens(user_id, expires_at desc);
create table identity.password_reset_tokens (
 id uuid primary key,
 user_id uuid not null references identity.users(id) on delete cascade,
 token_hash char(64) not null unique,
 expires_at timestamptz not null,
 used_at timestamptz,
 created_at timestamptz not null default now()
);
create index ix_password_reset_user on identity.password_reset_tokens(user_id, expires_at desc);
create table identity.email_outbox (
 id uuid primary key,
 recipient varchar(255) not null,
 template varchar(80) not null,
 payload jsonb not null,
 status varchar(20) not null default 'PENDING',
 attempts integer not null default 0,
 available_at timestamptz not null default now(),
 claimed_at timestamptz,
 sent_at timestamptz,
 last_error varchar(1000),
 created_at timestamptz not null default now()
);
create index ix_email_outbox_pending on identity.email_outbox(status, available_at) where status='PENDING';
