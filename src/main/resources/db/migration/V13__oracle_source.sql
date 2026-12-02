-- Issue #150: Oracle Recruiting Cloud careers sites (Oracle, Honeywell, American Express, ...) as a seventh job source.
alter table boards drop constraint boards_source_check;
alter table boards add constraint boards_source_check
    check (source in ('greenhouse', 'lever', 'ashby', 'keka', 'workday', 'eightfold', 'oracle'));
alter table postings drop constraint postings_source_check;
alter table postings add constraint postings_source_check
    check (source in ('greenhouse', 'lever', 'ashby', 'keka', 'workday', 'eightfold', 'oracle'));
