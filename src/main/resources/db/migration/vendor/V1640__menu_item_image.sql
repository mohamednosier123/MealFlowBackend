-- A menu item can point at a picture.
--
-- The picture itself lives in object storage (a Drive folder or a bucket); the row keeps only its public URL, so no binary
-- data ends up in Postgres and the client can cache and load it over the network.
alter table vendor.menu_items add column if not exists image_url text;
