-- The visit has a price of its own. The workshop declares it in its first offer, and it is charged to the company's
-- account only when the work stops there: if the job goes ahead, the work price covers the visit. A fee nobody declared
-- is no fee - nothing is charged out of the blue.
alter table maintenance.requests add column if not exists inspection_fee numeric(19,4);
alter table maintenance.requests drop constraint if exists maintenance_requests_inspection_fee_check;
alter table maintenance.requests add constraint maintenance_requests_inspection_fee_check
    check (inspection_fee is null or inspection_fee >= 0);
