-- A policy name is company wording, and the company works in Arabic: keep an Arabic wording next to it
-- so the employee reads the policy in the language of the app instead of seeing an English label.
ALTER TABLE pricing.subsidy_policies ADD COLUMN IF NOT EXISTS name_ar text;

UPDATE pricing.subsidy_policies SET name_ar = 'الشركة تدفع 20% من الأصناف'
 WHERE name_ar IS NULL AND name = 'Company pays 20% of meals';
UPDATE pricing.subsidy_policies SET name_ar = 'الشركة تدفع نص التوصيل'
 WHERE name_ar IS NULL AND name = 'Company pays half of delivery';
