-- An item that was bought and delivered can go back: wrong, damaged, not what was asked for. That is a state of its own,
-- not a cancellation of something that never happened, so the money the office boy collected for it can be given back to
-- the person who paid it.
alter table office.requests drop constraint if exists requests_status_check;
alter table office.requests add constraint requests_status_check
    check (status in ('REQUESTED','UNDER_REVIEW','PRICE_PROPOSED','APPROVED','PURCHASING','READY','DELIVERED','RETURNED','REJECTED','UNAVAILABLE','CANCELLED'));
