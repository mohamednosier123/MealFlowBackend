-- A dish on a buffet reads in the language of the person choosing it, the same way the rest of the catalogue does.
alter table buffet_items add column if not exists name_ar varchar(160);
alter table buffet_items add column if not exists name_en varchar(160);
update buffet_items set name_ar = name where name_ar is null;
alter table buffet_sessions add column if not exists name_ar varchar(160);
alter table buffet_sessions add column if not exists name_en varchar(160);
update buffet_sessions set name_ar = name where name_ar is null;
alter table buffet_items add column if not exists description_en varchar(1000);
alter table buffet_sessions add column if not exists description_en varchar(1000);
