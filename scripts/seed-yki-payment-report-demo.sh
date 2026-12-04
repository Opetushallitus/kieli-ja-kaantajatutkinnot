#!/usr/bin/env bash

set -euo pipefail

rates_only=false
case "${1:-}" in
  "") ;;
  --rates-only) rates_only=true ;;
  *) echo "Usage: $0 [--rates-only]" >&2; exit 1 ;;
esac

docker exec -i yki-postgres psql -X -U admin -d yki -v ON_ERROR_STOP=1 -v rates_only="$rates_only" <<'SQL'
BEGIN;

DO $rates$
DECLARE
  demo_schedule_id bigint;
BEGIN
  IF EXISTS (SELECT 1 FROM organizer_compensation_schedule) THEN
    RAISE EXCEPTION 'Compensation schedules already exist; fictional demo rates were not added';
  END IF;

  INSERT INTO organizer_compensation_schedule (effective_from)
  VALUES (DATE '2026-01-01')
  RETURNING id INTO demo_schedule_id;

  -- Fictional amounts for local demonstrations only, in euros.
  INSERT INTO organizer_compensation_rate (
    schedule_id, language_code, level_code, full_exam, read, listen, write, speak
  )
  SELECT demo_schedule_id, language_code, level_code,
    CASE level_code WHEN 'PERUS' THEN 100 WHEN 'KESKI' THEN 110 ELSE 120 END,
    25, 25, 40, 50
  FROM unnest(ARRAY['fin', 'swe', 'eng', 'spa', 'ita', 'fra', 'sme', 'deu', 'rus']) AS language_code
  CROSS JOIN unnest(ARRAY['PERUS', 'KESKI', 'YLIN']) AS level_code;

  RAISE NOTICE 'Created a fictional compensation schedule with 27 language/level rates';
END
$rates$;

\if :rates_only
\else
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
      ('1', 'Koko Perus', 'Demo', 'FULL', 'PERUS', 'ALL_PARTS', 'COMPLETED', 16500),
      ('2', 'Koko Keski', 'Demo', 'FULL', 'KESKI', 'ALL_PARTS', 'COMPLETED', 19000),
      ('3', 'Luke', 'Minen', 'READ_SPEAK', 'KESKI', 'READ', 'COMPLETED', 4300),
      ('4', 'Puhuminen', 'Demo', 'READ_SPEAK', 'KESKI', 'SPEAK', 'PAID_AND_CANCELLED', 8400),
      ('5', 'Kuuntelu ja kirjoittaminen', 'Demo', 'LISTEN_WRITE', 'KESKI', 'ALL_PARTS', 'COMPLETED', 11300)
    ) AS examples(number, first_name, last_name, session_type, level_code, partial_type, registration_state, amount)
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

    INSERT INTO person (oid, first_name, last_name, email, street_address, zip, post_office, phone_number)
    VALUES (
      'payment-report-demo-' || demo.number, demo.first_name, demo.last_name,
      'payment-report-demo-' || demo.number || '@example.invalid',
      'Testikatu 3', '99999', 'Jänkhäjärvi', '+35812345'
    );

    INSERT INTO participant (external_user_id, email)
    VALUES (
      'payment-report-demo-' || demo.number,
      'payment-report-demo-' || demo.number || '@example.invalid'
    )
    RETURNING id INTO participant_id;

    INSERT INTO registration (exam_session_id, participant_id, person_oid, state, partial_exam_type, form)
    VALUES (
      exam_session_id, participant_id, 'payment-report-demo-' || demo.number,
      demo.registration_state::registration_state, demo.partial_type::exam_session_ticket_type,
      jsonb_build_object(
        'first_name', demo.first_name,
        'last_name', demo.last_name,
        'email', 'payment-report-demo-' || demo.number || '@example.invalid',
        'street_address', 'Testikatu 3',
        'zip', '99999',
        'post_office', 'Jänkhäjärvi',
        'phone_number', '+35812345',
        'birthdate', '1990-01-01',
        'exam_lang', 'fi',
        'certificate_lang', 'fi'
      )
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
\endif

COMMIT;
SQL
