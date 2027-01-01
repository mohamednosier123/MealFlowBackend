-- A revision replaces the offer it corrects, and the row it replaces is kept so the price history stays readable. That
-- state needs a name the check constraint knows: SUPERSEDED is an offer that was replaced by a later one from the same
-- workshop, never a decision of the company's.
alter table maintenance.offers drop constraint if exists offers_status_check;
alter table maintenance.offers add constraint offers_status_check
    check (status in ('INVITED', 'OFFERED', 'SELECTED', 'NOT_CHOSEN', 'SUPERSEDED'));
