-- The work is confirmed once, and the record has to say who confirmed it and when:
-- the administrator or the person who asked for the work, and the other side sees the name.

alter table maintenance.requests add column if not exists confirmed_by uuid;
alter table maintenance.requests add column if not exists confirmed_at timestamptz;
