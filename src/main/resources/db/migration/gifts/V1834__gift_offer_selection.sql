-- The coordinator chooses one supplier's offer before the administrator approves a price, so a quotation can now be
-- SELECTED (chosen, waiting for the approval) or NOT_CHOSEN (the other suppliers' offers on the same campaign).
alter table gifts.quotes drop constraint if exists quotes_status_check;
alter table gifts.quotes add constraint quotes_status_check check (status in (
    'PROPOSED',    -- the supplier sent his price
    'SELECTED',    -- the coordinator picked this one
    'NOT_CHOSEN',  -- another supplier was picked
    'APPROVED',    -- the administrator approved the chosen price
    'DECLINED',
    'SUPERSEDED'));
