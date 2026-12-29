-- A vendor description follows the same rule as the names: one wording per language, picked by the reader.
alter table vendor.vendors add column description_ar varchar(500);
alter table vendor.vendors add column description_en varchar(500);

-- Existing rows carry one string; it is English in the demo data, so it becomes the English description.
update vendor.vendors set description_en = description where description is not null;
