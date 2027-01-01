-- The office boy's order follows the same rule as a restaurant order and a buffet reservation: money on the ledger
-- means the order cannot disappear. Reverse first, then delete. Preventive now, so the bug cannot arrive later.

create or replace function ledger.refuse_office_order_delete_with_entries() returns trigger as $$
begin
  if exists (select 1 from ledger.ledger_entries e where e.tenant_id = old.tenant_id and e.order_id = old.id) then
    raise exception 'This office order has ledger entries; reverse them before deleting the order (order %)', old.id;
  end if;
  return old;
end;
$$ language plpgsql;

drop trigger if exists trg_office_orders_refuse_delete_with_entries on office.orders;
create trigger trg_office_orders_refuse_delete_with_entries
  before delete on office.orders
  for each row execute function ledger.refuse_office_order_delete_with_entries();
