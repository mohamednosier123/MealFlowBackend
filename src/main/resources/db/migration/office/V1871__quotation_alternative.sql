-- A substitute item belongs to the price it was offered with. Two prices that offer different substitutes are two
-- different choices, so the name has to travel with the price instead of only with the request.
alter table office.quotations add column if not exists alternative varchar(300);
