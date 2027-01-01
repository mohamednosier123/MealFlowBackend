-- The delivery fee is not subsidised any more. A policy left from an older build is inert in the engine but still shows on
-- the administrator's screen, where it reads as a setting that does something. It is switched off, not deleted: the record
-- of what the company used to pay stays readable.
update pricing.subsidy_policies set active = false where kind = 'DELIVERY_FEE_PERCENTAGE' and active;
