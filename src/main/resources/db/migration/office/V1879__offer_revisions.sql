-- A workshop that finds more than it priced sends a second offer, and the first one has to stay: the reviewer needs to
-- see that the price went from 400 to 650, not just the final number. One vendor still has one live offer per request,
-- so the old unique pair becomes a unique pair among the live statuses and the history rows sit beside it.
alter table maintenance.offers drop constraint if exists offers_request_id_vendor_id_key;
create unique index if not exists ux_offers_live_per_vendor on maintenance.offers (request_id, vendor_id)
    where status in ('INVITED', 'OFFERED', 'SELECTED');
