-- A name per language instead of one string that holds both.
--
-- The catalog was seeded with "فول مدمس Foul medames" and every client had to guess where one language ends. Delivery apps
-- that work in both languages keep the two names apart and show the one the reader asked for, so a Latin brand name stays
-- Latin in an Arabic screen. These columns hold that. "name" stays as the combined display string so nothing that reads it
-- breaks, and existing rows are split once here: the Arabic part is everything before the first Latin letter.

alter table vendor.vendors add column if not exists name_ar text;
alter table vendor.vendors add column if not exists name_en text;
alter table vendor.menu_categories add column if not exists name_ar text;
alter table vendor.menu_categories add column if not exists name_en text;
alter table vendor.menu_items add column if not exists name_ar text;
alter table vendor.menu_items add column if not exists name_en text;

update vendor.vendors
   set name_ar = nullif(btrim(substring(name from '^[^A-Za-z]*')), ''),
       name_en = nullif(btrim(substring(name from '[A-Za-z].*')), '')
 where name_ar is null and name_en is null;

update vendor.menu_categories
   set name_ar = nullif(btrim(substring(name from '^[^A-Za-z]*')), ''),
       name_en = nullif(btrim(substring(name from '[A-Za-z].*')), '')
 where name_ar is null and name_en is null;

update vendor.menu_items
   set name_ar = nullif(btrim(substring(name from '^[^A-Za-z]*')), ''),
       name_en = nullif(btrim(substring(name from '[A-Za-z].*')), '')
 where name_ar is null and name_en is null;
