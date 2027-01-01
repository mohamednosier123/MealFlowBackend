-- Who actually came. The order is booked for a number of people; when they come for the food the operator marks them in
-- with how many of them turned up, which is the number the kitchen counts at the counter. It is a record, not a re-price:
-- the charge stays what the order was priced at, and marking the same order twice corrects the number instead of adding
-- a second attendance.
alter table buffet_reservations add column if not exists attended_count int;
alter table buffet_reservations add column if not exists attended_at timestamptz;
alter table buffet_reservations add column if not exists attended_by uuid;

alter table buffet_reservations drop constraint if exists buffet_reservations_attended_count_check;
alter table buffet_reservations add constraint buffet_reservations_attended_count_check
    check (attended_count is null or attended_count >= 0);
