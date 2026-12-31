-- The kitchen's prep time as it was when the order was placed: the cancel/edit cutoff is counted from it, so a vendor
-- changing their prep time later must not move the cutoff of an order that is already running.
ALTER TABLE ordering.orders ADD COLUMN IF NOT EXISTS prep_minutes integer;

UPDATE ordering.orders o
   SET prep_minutes = v.prep_minutes
  FROM vendor.vendors v
 WHERE o.vendor_id = v.id
   AND o.prep_minutes IS NULL
   AND v.prep_minutes IS NOT NULL;
