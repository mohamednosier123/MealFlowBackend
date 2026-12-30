-- Who pays for an item: the company, the employee, or a share of it. Null keeps the old behaviour, where the
-- company's subsidy policies decide, so every existing item stays exactly as it was.
alter table vendor.menu_items add column if not exists subsidy_owner varchar(16);
alter table vendor.menu_items add column if not exists subsidy_percent numeric(5,2);
alter table vendor.menu_items drop constraint if exists menu_items_subsidy_owner_check;
alter table vendor.menu_items add constraint menu_items_subsidy_owner_check
    check (subsidy_owner is null or subsidy_owner in ('COMPANY', 'EMPLOYEE', 'PARTIAL'));
