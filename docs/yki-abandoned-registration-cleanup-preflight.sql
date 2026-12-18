-- Run with psql -X -v ON_ERROR_STOP=1. Read-only; no cleanup is performed.
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '60s';

-- Classify age/state/form candidates using the same three reference checks as the job.
-- Counts can overlap. Other foreign-key references can still prevent deletion.
WITH candidates AS (
    SELECT r.* FROM registration r
    JOIN exam_session es ON es.id = r.exam_session_id
    JOIN exam_date ed ON ed.id = es.exam_date_id
    WHERE r.state = 'STARTED' AND r.form IS NULL
      AND ed.exam_date + INTERVAL '2 months'
          <= (CURRENT_TIMESTAMP AT TIME ZONE 'Europe/Helsinki')::date
), dependencies AS (
    SELECT r.*,
        EXISTS (SELECT 1 FROM registration_login_link l WHERE l.registration_id = r.id) AS login_link_reference,
        EXISTS (SELECT 1 FROM login_link l WHERE l.registration_id = r.id) AS legacy_login_link_reference,
        EXISTS (SELECT 1 FROM free_registration f WHERE f.registration_id = r.id) AS education_reference
    FROM candidates r
), classified AS (
    SELECT r.*, login_link_reference OR legacy_login_link_reference
        OR education_reference AS has_pre_submission_reference
    FROM dependencies r
)
SELECT count(*) AS age_state_form_candidates,
       count(*) FILTER (WHERE NOT has_pre_submission_reference) AS cleanup_candidates,
       count(*) FILTER (WHERE has_pre_submission_reference) AS retained_due_to_pre_submission_references,
       count(*) FILTER (WHERE login_link_reference) AS with_registration_login_links,
       count(*) FILTER (WHERE legacy_login_link_reference) AS with_legacy_login_links,
       count(*) FILTER (WHERE education_reference) AS with_education_records
FROM classified;

-- Inspect deployed foreign keys, including ones absent from the repository snapshot.
SELECT conrelid::regclass AS referencing_table, conname, convalidated,
       pg_get_constraintdef(oid) AS definition
FROM pg_constraint
WHERE contype = 'f'
  AND confrelid IN ('registration'::regclass, 'identity'::regclass, 'free_registration'::regclass)
ORDER BY conrelid::regclass::text, conname;

SELECT count(*) AS existing_education_orphans_preserved
FROM free_registration f
WHERE NOT EXISTS (SELECT 1 FROM registration r WHERE r.id = f.registration_id);

-- Measure the same reference-aware candidate selection used by the job, without writes.
EXPLAIN (ANALYZE, BUFFERS)
SELECT r.id FROM registration r
WHERE r.id > 0
  AND r.state = 'STARTED' AND r.form IS NULL
  AND EXISTS (
      SELECT 1 FROM exam_session es JOIN exam_date ed ON ed.id = es.exam_date_id
      WHERE es.id = r.exam_session_id AND ed.exam_date + INTERVAL '2 months'
          <= (CURRENT_TIMESTAMP AT TIME ZONE 'Europe/Helsinki')::date
  )
  AND NOT EXISTS (SELECT 1 FROM registration_login_link l WHERE l.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM login_link l WHERE l.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM free_registration f WHERE f.registration_id = r.id)
ORDER BY r.id
LIMIT 100;

ROLLBACK;
