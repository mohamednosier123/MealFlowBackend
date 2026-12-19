-- Every gateway notification is processed once: a provider that retries the same event id gets a harmless "duplicate".
create table payment_webhook_events (
 event_id varchar(180) not null,
 provider varchar(40) not null,
 received_at timestamptz not null default now(),
 primary key (provider, event_id)
);
