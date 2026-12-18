-- Run with psql -X -v ON_ERROR_STOP=1. Read-only; no cleanup is performed.
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '60s';

-- Classify all age/state/form candidates. Dependency counts can overlap.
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
        EXISTS (SELECT 1 FROM registration_payment_link l WHERE l.registration_id = r.id) AS payment_link_reference,
        EXISTS (SELECT 1 FROM free_registration f WHERE f.registration_id = r.id) AS education_reference,
        EXISTS (SELECT 1 FROM registration_change_event e WHERE e.registration_id = r.id) AS event_reference,
        EXISTS (SELECT 1 FROM exam_session_ticket t WHERE t.registration_id = r.id) AS ticket_reference,
        EXISTS (SELECT 1 FROM payment p WHERE p.registration_id = r.id)
          OR EXISTS (SELECT 1 FROM exam_payment_new p WHERE p.registration_id = r.id)
          OR EXISTS (SELECT 1 FROM registration_payment p WHERE p.registration_id = r.id) AS payment_reference,
        EXISTS (SELECT 1 FROM registration_evaluation e WHERE e.registration_id = r.id) AS evaluation_reference,
        EXISTS (SELECT 1 FROM quarantine_review q WHERE q.registration_id = r.id) AS review_reference
    FROM candidates r
), classified AS (
    SELECT r.*, login_link_reference OR legacy_login_link_reference OR payment_link_reference
        OR education_reference OR event_reference OR ticket_reference OR payment_reference
        OR evaluation_reference OR review_reference AS has_dependent_reference,
        is_transfered OR original_exam_session_id IS NOT NULL
          OR quarantine_id IS NOT NULL OR reviewed IS NOT NULL AS has_historical_flags
    FROM dependencies r
)
SELECT count(*) AS age_state_form_candidates,
       count(*) FILTER (WHERE NOT has_dependent_reference AND NOT has_historical_flags) AS removable_registrations,
       count(*) FILTER (WHERE has_dependent_reference) AS retained_due_to_references,
       count(*) FILTER (WHERE has_historical_flags) AS retained_due_to_historical_flags,
       count(*) FILTER (WHERE login_link_reference) AS with_registration_login_links,
       count(*) FILTER (WHERE legacy_login_link_reference) AS with_legacy_login_links,
       count(*) FILTER (WHERE payment_link_reference) AS with_payment_links,
       count(*) FILTER (WHERE education_reference) AS with_education_records,
       count(*) FILTER (WHERE event_reference) AS with_change_events,
       count(*) FILTER (WHERE ticket_reference) AS with_tickets,
       count(*) FILTER (WHERE payment_reference) AS with_payments,
       count(*) FILTER (WHERE evaluation_reference) AS with_evaluations,
       count(*) FILTER (WHERE review_reference) AS with_quarantine_reviews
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
  AND NOT r.is_transfered AND r.original_exam_session_id IS NULL
  AND r.quarantine_id IS NULL AND r.reviewed IS NULL
  AND NOT EXISTS (SELECT 1 FROM registration_login_link l WHERE l.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM login_link l WHERE l.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM registration_payment_link l WHERE l.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM free_registration f WHERE f.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM registration_change_event e WHERE e.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM exam_session_ticket t WHERE t.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM payment p WHERE p.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM exam_payment_new p WHERE p.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM registration_payment p WHERE p.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM registration_evaluation e WHERE e.registration_id = r.id)
  AND NOT EXISTS (SELECT 1 FROM quarantine_review q WHERE q.registration_id = r.id)
ORDER BY r.id
LIMIT 100;

ROLLBACK;
