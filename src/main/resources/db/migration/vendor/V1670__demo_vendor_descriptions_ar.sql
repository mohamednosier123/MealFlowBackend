-- The demo vendors already existed when descriptions became per-language, and there is no vendor-edit endpoint yet, so
-- their Arabic wording is filled here. New vendors get it from DevMenuSeeder and from the create request.
update vendor.vendors set description_ar = 'قهوة ومشروبات باردة ومخبوزات'
 where name = 'Demo Coffee Corner' and description_ar is null;
update vendor.vendors set description_ar = 'فطار مصري وساندوتشات'
 where name = 'بشندي Beshendy' and description_ar is null;
