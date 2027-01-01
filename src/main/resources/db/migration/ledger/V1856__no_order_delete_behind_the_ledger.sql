-- The ledger is append-only, so an order that has money on it cannot simply disappear: a deleted order would leave
-- its charge behind with nothing to explain it. Deleting such an order must fail and the caller must reverse first.

create or replace function ledger.refuse_order_delete_with_entries() returns trigger as $$
begin
  if exists (select 1 from ledger.ledger_entries e where e.tenant_id = old.tenant_id and e.order_id = old.id) then
    raise exception 'This order has ledger entries; reverse them before deleting the order (order %)', old.id;
  end if;
  return old;
end;
$$ language plpgsql;

drop trigger if exists trg_orders_refuse_delete_with_entries on ordering.orders;
create trigger trg_orders_refuse_delete_with_entries
  before delete on ordering.orders
  for each row execute function ledger.refuse_order_delete_with_entries();
