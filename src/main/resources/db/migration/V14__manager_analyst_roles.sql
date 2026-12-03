-- Issue #174: product and program management, data and business analysis, and engineering management join the
-- job families. Open postings already tagged "other" whose titles name these roles are re-tagged with the same
-- title rules as the fallback tagger, so they show on /live and in /jobs straight away. New postings get the
-- families from tagging.

alter table posting_tags drop constraint posting_tags_role_category_check;
alter table posting_tags add constraint posting_tags_role_category_check check (role_category in (
    'backend', 'frontend', 'fullstack', 'mobile', 'data_engineering', 'data_science_ml',
    'devops_sre_cloud', 'qa_test', 'security', 'embedded',
    'product_management', 'data_analysis', 'engineering_management', 'other'));

-- Managers first, as in FallbackTagger, so an engineering manager isn't read as a product manager.
update posting_tags t set role_category = 'engineering_management'
from postings p
where p.id = t.posting_id and t.role_category = 'other' and p.closed_at is null
  and p.title ~* '(^|[^a-z0-9])(engineering manager|software development manager|manager,? (software )?engineering|head of engineering|director,? (of )?engineering|engineering director|vp,? (of )?engineering|engineering lead)([^a-z0-9]|$)';

update posting_tags t set role_category = 'product_management'
from postings p
where p.id = t.posting_id and t.role_category = 'other' and p.closed_at is null
  and p.title ~* '(^|[^a-z0-9])(product manager|product owner|program manager|programme manager|project manager|product management|program management)([^a-z0-9]|$)';

update posting_tags t set role_category = 'data_analysis'
from postings p
where p.id = t.posting_id and t.role_category = 'other' and p.closed_at is null
  and p.title ~* '(^|[^a-z0-9])(data analyst|business analyst|product analyst|bi analyst|business intelligence|analytics analyst|reporting analyst|insights analyst|data analytics|business analytics|business analysis|mis analyst)([^a-z0-9]|$)';

-- The old rules read any "manager" as staff+, so an "Associate Product Manager" or an analyst's "Assistant
-- Manager" grade was staff+. Where that "manager" is the only level word, the stated years decide instead.
update posting_tags t set seniority = 'unknown'
from postings p
where p.id = t.posting_id and p.closed_at is null
  and t.role_category in ('product_management', 'data_analysis') and t.seniority = 'staff_plus'
  and p.title ~* '(^|[^a-z0-9])(product manager|product owner|program manager|programme manager|project manager|assistant manager|asst.? manager|deputy manager)([^a-z0-9]|$)'
  and not p.title ~* '(^|[^a-z0-9])(staff|principal|architect|director|head of|vp|vice president|senior manager)([^a-z0-9]|$)';
