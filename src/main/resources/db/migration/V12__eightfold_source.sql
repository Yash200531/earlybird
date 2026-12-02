-- Issue #118: Eightfold career sites (Microsoft's first) as a sixth job source.
alter table boards drop constraint boards_source_check;
alter table boards add constraint boards_source_check
    check (source in ('greenhouse', 'lever', 'ashby', 'keka', 'workday', 'eightfold'));
alter table postings drop constraint postings_source_check;
alter table postings add constraint postings_source_check
    check (source in ('greenhouse', 'lever', 'ashby', 'keka', 'workday', 'eightfold'));
