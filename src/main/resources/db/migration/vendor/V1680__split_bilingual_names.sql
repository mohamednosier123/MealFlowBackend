-- Items and categories seeded before names were stored per language carry one string with both halves
-- ("كرواسون زبدة Butter croissant"). An Arabic screen then shows both. Split the existing rows once: the Arabic part is
-- everything before the first Latin letter, the English part is from that letter on. Rows that already have name_ar or
-- name_en, or that hold only one language, are left alone.
update vendor.menu_items set
    name_ar = nullif(trim(regexp_replace(name, '[A-Za-z].*$', '')), ''),
    name_en = nullif(trim(substring(name from '[A-Za-z].*$')), '')
 where name_ar is null and name_en is null
   and name ~ '[A-Za-z]' and name ~ '[ء-ي]';

update vendor.menu_categories set
    name_ar = nullif(trim(regexp_replace(name, '[A-Za-z].*$', '')), ''),
    name_en = nullif(trim(substring(name from '[A-Za-z].*$')), '')
 where name_ar is null and name_en is null
   and name ~ '[A-Za-z]' and name ~ '[ء-ي]';

update vendor.vendors set
    name_ar = nullif(trim(regexp_replace(name, '[A-Za-z].*$', '')), ''),
    name_en = nullif(trim(substring(name from '[A-Za-z].*$')), '')
 where name_ar is null and name_en is null
   and name ~ '[A-Za-z]' and name ~ '[ء-ي]';
