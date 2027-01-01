-- The employee saying he has the item is its own fact, not the same thing as the office boy handing it over. The office
-- boy may have marked it delivered already, and the request then stayed DELIVERED with nothing recording that the person
-- actually took it: received_at and received_by are that record, and the timeline gets a RECEIVED event for it.
alter table office.requests add column if not exists received_at timestamptz;
alter table office.requests add column if not exists received_by uuid;
