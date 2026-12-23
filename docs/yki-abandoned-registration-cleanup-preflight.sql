-- Run with psql -X -v ON_ERROR_STOP=1. Read-only; no cleanup is performed.
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '60s';

-- Count eligible registrations and their draft/history records. Other foreign keys can block deletion.
WITH candidates AS (
    SELECT r.id FROM registration r
    JOIN exam_session es ON es.id = r.exam_session_id
    JOIN exam_date ed ON ed.id = es.exam_date_id
    WHERE r.state = 'STARTED' AND r.form IS NULL
      AND ed.exam_date + INTERVAL '2 months'
          <= (CURRENT_TIMESTAMP AT TIME ZONE 'Europe/Helsinki')::date
)
SELECT (SELECT count(*) FROM candidates) AS cleanup_candidates,
       (SELECT count(*) FROM registration_login_link WHERE registration_id IN (SELECT id FROM candidates)) AS registration_login_links_to_delete,
       (SELECT count(*) FROM login_link WHERE registration_id IN (SELECT id FROM candidates)) AS legacy_login_links_to_delete,
       (SELECT count(*) FROM free_registration WHERE registration_id IN (SELECT id FROM candidates)) AS education_records_to_delete,
       (SELECT count(*) FROM registration_change_event WHERE registration_id IN (SELECT id FROM candidates)) AS historical_events_to_preserve;

-- Optional education support tables need their deployed definitions checked before rollout.
SELECT name, to_regclass(name) AS deployed_table
FROM (VALUES ('free_attachment'), ('free_comment'), ('free_supplement_req')) AS tables(name);

-- Inspect deployed foreign keys, including ones absent from the repository snapshot.
SELECT conrelid::regclass AS referencing_table, conname, convalidated,
       pg_get_constraintdef(oid) AS definition
FROM pg_constraint
WHERE contype = 'f'
  AND confrelid IN ('registration'::regclass, 'identity'::regclass, 'free_registration'::regclass, 'registration_change_event'::regclass)
ORDER BY conrelid::regclass::text, conname;

SELECT count(*) AS existing_education_orphans_preserved
FROM free_registration f
WHERE NOT EXISTS (SELECT 1 FROM registration r WHERE r.id = f.registration_id);

-- Measure the same age/state/form candidate selection used by the job, without writes.
EXPLAIN (ANALYZE, BUFFERS)
SELECT r.id FROM registration r
WHERE r.id > 0
  AND r.state = 'STARTED' AND r.form IS NULL
  AND EXISTS (
      SELECT 1 FROM exam_session es JOIN exam_date ed ON ed.id = es.exam_date_id
      WHERE es.id = r.exam_session_id AND ed.exam_date + INTERVAL '2 months'
          <= (CURRENT_TIMESTAMP AT TIME ZONE 'Europe/Helsinki')::date
  )
ORDER BY r.id
LIMIT 100;

ROLLBACK;
