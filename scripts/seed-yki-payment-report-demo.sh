#!/usr/bin/env bash

set -euo pipefail

docker exec -i yki-postgres psql -X -U admin -d yki -v ON_ERROR_STOP=1 <<'SQL'
BEGIN;

DO $demo$
DECLARE
  organizer_id bigint;
  exam_date_id bigint;
  exam_session_id bigint;
  participant_id bigint;
  registration_id bigint;
  demo_exam_date date := (date_trunc('month', current_date) - interval '1 month' + interval '14 days')::date;
  demo record;
BEGIN
  SELECT id INTO organizer_id
  FROM organizer
  WHERE oid = '1.2.246.562.10.28646781493' AND deleted_at IS NULL;

  IF organizer_id IS NULL THEN
    RAISE EXCEPTION 'The bundled local test organizer is missing';
  END IF;

  IF EXISTS (SELECT 1 FROM person WHERE oid LIKE 'payment-report-demo-%') THEN
    RAISE EXCEPTION 'Payment report demo data already exists; no changes were made';
  END IF;

  FOR demo IN
    SELECT * FROM (VALUES
      ('1', 'Koko Perus', 'FULL', 'PERUS', 'ALL_PARTS', 'COMPLETED', 16500),
      ('2', 'Koko Keski', 'FULL', 'KESKI', 'ALL_PARTS', 'COMPLETED', 19000),
      ('3', 'Lukeminen', 'READ_SPEAK', 'KESKI', 'READ', 'COMPLETED', 4300),
      ('4', 'Puhuminen', 'READ_SPEAK', 'KESKI', 'SPEAK', 'PAID_AND_CANCELLED', 8400),
      ('5', 'Kuuntelu ja kirjoittaminen', 'LISTEN_WRITE', 'KESKI', 'ALL_PARTS', 'COMPLETED', 11300)
    ) AS examples(number, first_name, session_type, level_code, partial_type, registration_state, amount)
  LOOP
    INSERT INTO exam_date (exam_date, registration_start_date, registration_end_date, exam_type)
    VALUES (demo_exam_date, demo_exam_date - 60, demo_exam_date - 30, demo.session_type)
    RETURNING id INTO exam_date_id;

    INSERT INTO exam_session (
      organizer_id, exam_date_id, language_code, level_code, type, max_participants,
      max_participants_read_listen, max_participants_speak_write
    )
    VALUES (
      organizer_id, exam_date_id, 'fin', demo.level_code, demo.session_type::exam_session_type,
      20, 20, 20
    )
    RETURNING id INTO exam_session_id;

    INSERT INTO person (oid, first_name, last_name, email)
    VALUES (
      'payment-report-demo-' || demo.number, demo.first_name, 'Demo',
      'payment-report-demo-' || demo.number || '@example.invalid'
    );

    INSERT INTO participant (external_user_id, email)
    VALUES (
      'payment-report-demo-' || demo.number,
      'payment-report-demo-' || demo.number || '@example.invalid'
    )
    RETURNING id INTO participant_id;

    INSERT INTO registration (exam_session_id, participant_id, person_oid, state, partial_exam_type)
    VALUES (
      exam_session_id, participant_id, 'payment-report-demo-' || demo.number,
      demo.registration_state::registration_state, demo.partial_type::exam_session_ticket_type
    )
    RETURNING id INTO registration_id;

    INSERT INTO exam_payment_new (registration_id, state, amount, reference, transaction_id, href, paid_at)
    VALUES (
      registration_id, 'PAID', demo.amount,
      'payment-report-demo-' || demo.number,
      'payment-report-demo-' || demo.number,
      'https://example.invalid/payment-report-demo/' || demo.number,
      demo_exam_date - interval '31 days'
    );
  END LOOP;

  RAISE NOTICE 'Created 5 fictional payment report registrations for exam date %', demo_exam_date;
END
$demo$;

COMMIT;
SQL
