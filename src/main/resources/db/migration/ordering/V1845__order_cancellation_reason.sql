-- Why an order was called off, in the words of whoever called it off. Kept on the order itself so the employee's
-- statement can say it without reading the audit trail.
alter table ordering.orders add column if not exists cancellation_reason varchar(300);
