-- A buffet reservation is priced like any other order: the company's share and the employee's share are kept apart,
-- so the allowance and the ledger treat a buffet exactly like a meal.
alter table buffet_reservations add column if not exists company_subsidy numeric(14,2) not null default 0;
alter table buffet_reservations add column if not exists employee_pays numeric(14,2) not null default 0;
