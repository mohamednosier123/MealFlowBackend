-- How long the restaurant needs from order to ready. Shown on the restaurant card and on the menu header so a
-- person can tell whether it arrives before their next meeting. Null means "not stated yet", which the app hides.
alter table vendor.vendors add column prep_minutes int
    check (prep_minutes is null or (prep_minutes between 5 and 240));
update vendor.vendors set prep_minutes = 30 where prep_minutes is null;
