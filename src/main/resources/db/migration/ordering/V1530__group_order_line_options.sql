-- Sizes and add-ons in shared orders: the same dish with different choices is a different line.
alter table ordering.group_order_lines add column option_ids varchar(400) not null default '';
alter table ordering.group_order_lines add column options varchar(500);
alter table ordering.group_order_lines drop constraint uq_group_line;
alter table ordering.group_order_lines add constraint uq_group_line unique (group_order_id, employee_id, item_id, option_ids);
alter table ordering.order_items add column option_ids varchar(400) not null default '';
