-- Run with psql -X -v ON_ERROR_STOP=1. Read-only; no cleanup is performed.
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '60s';

-- Eligibility and dependencies. Counts overlap; they must not be added together.
WITH candidates AS (
    SELECT r.* FROM registration r
    JOIN exam_session es ON es.id = r.exam_session_id
    JOIN exam_date ed ON ed.id = es.exam_date_id
    WHERE r.state = 'STARTED' AND r.form IS NULL
      AND ed.exam_date + INTERVAL '2 months'
          <= (CURRENT_TIMESTAMP AT TIME ZONE 'Europe/Helsinki')::date
)
SELECT count(*) AS eligible_registrations,
       count(*) FILTER (WHERE identity_id IS NULL) AS without_identity,
       count(DISTINCT identity_id) AS associated_identities,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM registration other WHERE other.identity_id = r.identity_id
             AND other.id NOT IN (SELECT id FROM candidates)
       )) AS registrations_sharing_identity_with_retained_registration,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM registration_login_link l WHERE l.registration_id = r.id
       )) AS with_registration_login_links,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM login_link l WHERE l.registration_id = r.id
       )) AS with_legacy_login_links,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM registration_payment_link l WHERE l.registration_id = r.id
       )) AS with_payment_links,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM free_registration f WHERE f.registration_id = r.id
       )) AS with_draft_education,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM exam_session_ticket t WHERE t.registration_id = r.id
       )) AS with_ticket_references,
       count(*) FILTER (WHERE
           EXISTS (SELECT 1 FROM payment p WHERE p.registration_id = r.id)
           OR EXISTS (SELECT 1 FROM exam_payment_new p WHERE p.registration_id = r.id)
           OR EXISTS (SELECT 1 FROM registration_payment p WHERE p.registration_id = r.id)
       ) AS with_payment_records,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM registration_evaluation e WHERE e.registration_id = r.id
       )) AS with_evaluations,
       count(*) FILTER (WHERE r.quarantine_id IS NOT NULL OR r.reviewed IS NOT NULL OR EXISTS (
           SELECT 1 FROM quarantine_review q WHERE q.registration_id = r.id
       )) AS with_quarantine_or_review,
       count(*) FILTER (WHERE r.is_transfered OR r.original_exam_session_id IS NOT NULL)
           AS with_transfer_history,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM registration_change_event e WHERE e.registration_id = r.id
             AND (e.registration_state <> 'STARTED' OR e.event NOT IN ('INIT', 'START'))
       )) AS with_non_initial_history,
       count(*) FILTER (WHERE EXISTS (
           SELECT 1 FROM free_registration f
           JOIN registration other ON other.free_registration_id = f.free_registration_id
           WHERE f.registration_id = r.id AND other.id <> r.id
       )) AS with_shared_education_record
FROM candidates r;

-- Inspect all deployed foreign keys, including ones absent from the repository snapshot.
SELECT conrelid::regclass AS referencing_table, conname, convalidated,
       pg_get_constraintdef(oid) AS definition
FROM pg_constraint
WHERE contype = 'f'
  AND confrelid IN ('registration'::regclass, 'identity'::regclass, 'free_registration'::regclass)
ORDER BY conrelid::regclass::text, conname;

-- Draft review/attachment tables are not present in every deployment. Execute only SELECTs
-- for tables that exist. Identifiers come from this fixed list, not application/user input.
SELECT format(
    'SELECT %L AS supporting_table, count(DISTINCT r.id) AS eligible_with_supporting_data
     FROM %I child JOIN free_registration f ON f.free_registration_id = child.free_registration_id
     JOIN registration r ON r.id = f.registration_id
     JOIN exam_session es ON es.id = r.exam_session_id
     JOIN exam_date ed ON ed.id = es.exam_date_id
     WHERE r.state = ''STARTED'' AND r.form IS NULL
       AND ed.exam_date + INTERVAL ''2 months''
           <= (CURRENT_TIMESTAMP AT TIME ZONE ''Europe/Helsinki'')::date', table_name, table_name)
FROM (VALUES ('free_attachment'), ('free_comment'), ('free_supplement_req')) AS tables(table_name)
WHERE to_regclass(table_name) IS NOT NULL
\gexec

SELECT count(*) AS existing_education_orphans_preserved
FROM free_registration f
WHERE NOT EXISTS (SELECT 1 FROM registration r WHERE r.id = f.registration_id);

-- Measure candidate selection without row locks or writes in this read-only transaction.
EXPLAIN (ANALYZE, BUFFERS)
SELECT r.id, r.identity_id
FROM registration r
JOIN exam_session es ON es.id = r.exam_session_id
JOIN exam_date ed ON ed.id = es.exam_date_id
WHERE r.id > 0 AND r.state = 'STARTED' AND r.form IS NULL
  AND ed.exam_date + INTERVAL '2 months'
      <= (CURRENT_TIMESTAMP AT TIME ZONE 'Europe/Helsinki')::date
ORDER BY r.id
LIMIT 100;

ROLLBACK;
