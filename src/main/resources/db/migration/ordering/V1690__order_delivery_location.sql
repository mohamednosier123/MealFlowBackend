-- Where this order goes. A snapshot taken when the order is placed, so a later change to the company pin does not move
-- orders that were already sent. The note is the human part: floor, room, desk.
alter table ordering.orders add column delivery_latitude  numeric(9,6);
alter table ordering.orders add column delivery_longitude numeric(9,6);
alter table ordering.orders add column delivery_label     varchar(200);
alter table ordering.orders add column delivery_note      varchar(300);

-- When the order should land. Null means "as soon as possible"; a timestamp means the customer picked an arrival time.
alter table ordering.orders add column scheduled_for timestamptz;
