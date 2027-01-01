-- A shared order is paid either in cash by the organizer at the restaurant, or later by the company in its
-- settlement. The two cases move money in different directions, so the order has to say which one it is.
alter table ordering.group_orders add column if not exists payment_mode varchar(16) not null default 'DEFERRED';
