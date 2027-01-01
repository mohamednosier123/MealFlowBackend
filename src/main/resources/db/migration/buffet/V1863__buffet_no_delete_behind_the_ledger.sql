-- The same rule the ledger already applies to orders: a buffet reservation with money on it cannot disappear,
-- or its charge is left behind with nothing to explain it. Cancelling is a status, not a delete.

create or replace function ledger.refuse_buffet_delete_with_entries() returns trigger as $$
begin
  if exists (select 1 from ledger.ledger_entries e where e.tenant_id = old.tenant_id and e.order_id = old.id) then
    raise exception 'This buffet reservation has ledger entries; cancel it instead of deleting it (reservation %)', old.id;
  end if;
  return old;
end;
$$ language plpgsql;

drop trigger if exists trg_buffet_refuse_delete_with_entries on public.buffet_reservations;
create trigger trg_buffet_refuse_delete_with_entries
  before delete on public.buffet_reservations
  for each row execute function ledger.refuse_buffet_delete_with_entries();
