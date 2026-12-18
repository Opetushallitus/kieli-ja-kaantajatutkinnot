# Abandoned registration cleanup

The YKI Java backend removes registrations whose state is `STARTED`, whose `form` is SQL
`NULL`, and whose exam date plus two calendar months is on or before the run's Helsinki date.
The date comes from the current `exam_session_id`, through `exam_session.exam_date_id`.
Both admission and queue registrations qualify, including legacy registrations without an
identity. The first run also processes existing overdue registrations.

An exam on 31 December becomes eligible on 28 February (29 February in a leap year).
The comparison adds months to the exam date; subtracting months from today's date is not
equivalent at month ends. Registration creation and expiry timestamps do not affect eligibility.

## Schedule and limits

- Daily at **02:15 Europe/Helsinki**, with ShedLock name `abandonedRegistrationCleanup`.
- Both `app.v2.enabled` and the cleanup enablement property must be `true` for the job to
  be scheduled. A missing or false V2 flag disables cleanup and its monitoring.
- `app.scheduling.abandoned-registration-cleanup.enabled` is `true` in the application and
  `false` in the PostgreSQL test profile. Override it to `false` to disable the job.
  The Spring environment-variable equivalent is
  `APP_SCHEDULING_ABANDONEDREGISTRATIONCLEANUP_ENABLED`.
- Each transaction inspects at most 100 registrations, with a 30-second transaction timeout,
  20-second statement timeout and 2-second lock timeout. At most 100 batches start per run,
  and no new batch starts after four minutes. ShedLock lasts at most ten minutes.
- Locked registrations, sessions and exam dates are skipped and retried on a later run.
  The cursor advances past inconsistent records within a run. Each daily run starts again
  at the beginning, so skipped records are reconsidered.

Each batch commits independently. A failed batch rolls back all its changes, ends that run,
and is retried on the next run. Previously committed batches remain committed. Persistent
inconsistencies or repeated run-limit warnings require investigation; they can consume the
daily processing budget and delay later candidates.

## Related records

Cleanup explicitly deletes registration-specific login links (both new and legacy), payment
links, draft `free_registration` education details and initial change events. It clears the
registration reference on `exam_session_ticket` while preserving the ticket itself.

Registrations with payments, evaluations, quarantine/review references, transfer history,
non-initial change events, or draft education records referenced by another registration are
preserved and counted as inconsistent. The `free_attachment`, `free_comment` and
`free_supplement_req` models have no table migrations in this repository. Where those tables
exist, their associated applications are also preserved for investigation. Supporting files
are not deleted by this feature.

Only identities belonging to registrations actually deleted are considered for deletion.
An identity is preserved while any registration, registration login link or registration
payment link still references it. Checks include soft-deleted link records. Shared person
and participant records are preserved.

The migration `2026-12-18-protect-free-registration-parent` adds a foreign key from
`free_registration.registration_id` to `registration.id`. This closes a concurrent-write
gap: saving draft education details cannot create an orphan during cleanup. The constraint
is `NOT VALID`, so existing orphan records are left unchanged while new writes and parent
deletes are checked. Review historical orphans separately before validating the constraint.

This phase does not remove email-only forms, `{}`, JSON `null`, cancelled/expired registrations,
unrelated orphan identities, person/participant records, stored emails or email attachments.
Opening an email login link writes an email-only form before submission, so such abandoned
attempts deliberately remain outside this phase.

## Before enabling in an environment

1. Deploy with the cleanup property overridden to `false` while reviewing the backlog.
2. Run [the read-only preflight script](yki-abandoned-registration-cleanup-preflight.sql)
   using `psql -X -v ON_ERROR_STOP=1 "$YKI_DATABASE_URL" -f docs/yki-abandoned-registration-cleanup-preflight.sql`
   with the environment's usual database connection. The script prints counts and schema
   information, not names, addresses, form contents or link codes.
3. Compare the deployed foreign keys with the dependency handling above. Investigate
   additional references and inconsistent records before enabling deletion. The repository's
   schema snapshot does not prove that every deployed database has identical constraints.
4. Inspect the script's query plan and existing indexes against the actual data volume.
   In particular, check candidate selection and child-table `registration_id` / `identity_id`
   lookups. Add measured, deployment-appropriate indexes if needed; this feature does not
   add speculative indexes or run a one-off data deletion in Liquibase.
5. Enable the cleanup property with V2 enabled and inspect the first daily run's
   committed-batch and completion logs.

The preflight script is not part of database initialization or Liquibase. It can run before
the new foreign key is installed. It does not execute the cleanup or change stored data.

## Monitoring

Batch logs include counts of deleted registrations, identities, links, draft education rows,
events and released tickets, plus identities retained in that batch. An identity shared
across multiple batches may be retained in one batch and removed by a later batch; the
retained count is not a permanent-retention total.

Failures and inconsistent candidates use `[ERROR_SCHEDULED_TASK]`. Run-limit warnings indicate
that work may remain. No forms, email addresses or link codes are logged by cleanup.

`ScheduledTaskMonitor` checks this job only when both V2 and cleanup are enabled. Its maximum age is 26 hours,
allowing for the 25-hour autumn DST day. A missing lock row has a 26-hour startup grace
period for the first scheduled run. Existing stale lock rows are checked immediately.
ShedLock age records execution attempts, not successful completion; inspect failure logs too.

## Verification

From `backend/yki`, run `./mvnw verify` with Docker available. The PostgreSQL cleanup tests
cover calendar boundaries, exact form/state scope, dependent deletion, shared identities,
preserved historical data, batch progression, idempotency, rollback, concurrent submission
and concurrent education saves. Scheduler tests cover the Helsinki date, enablement,
bounded runs, retry after failure and monitoring thresholds.
