-- The wording under a dish name follows the reader's language too, like the rest of the catalogue.
alter table buffet_items add column if not exists description_en varchar(1000);
alter table buffet_sessions add column if not exists description_en varchar(1000);
