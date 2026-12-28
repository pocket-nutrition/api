-- A report that does not say which client sent it is stored as 'unknown', not 'sandbox'.
-- Until now the apps sent no source_surface, so existing 'sandbox' rows mix real sandbox reports with
-- phone reports: they are relabelled 'unknown', the only honest value for them.
ALTER TABLE feedback_report ALTER COLUMN source_surface SET DEFAULT 'unknown';
UPDATE feedback_report SET source_surface = 'unknown' WHERE source_surface = 'sandbox';
