create schema if not exists media;

-- Pictures the app serves itself: the bytes live here so nothing depends on an external drive or bucket.
-- Demo scale only; a real catalogue belongs in object storage.
create table media.images (
    id           uuid primary key,
    tenant_id    uuid not null,
    content_type varchar(60) not null,
    bytes        bytea not null,
    byte_size    int not null,
    created_at   timestamptz not null default now()
);
