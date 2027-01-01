-- "CREDIT" said nothing about how long; the office boy's week is its own thing, and the screen and the reports need to
-- say so. The rows that were week credit become CREDIT_WEEK; nothing else about them changes.
update office.orders set payment_method='CREDIT_WEEK' where payment_method='CREDIT';
update office.requests set payment_method='CREDIT_WEEK' where payment_method='CREDIT';
