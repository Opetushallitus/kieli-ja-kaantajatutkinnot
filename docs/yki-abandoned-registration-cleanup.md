# Abandoned registration cleanup

The YKI Java backend removes registrations whose state is `STARTED`, whose `form` is SQL
`NULL`, and whose exam date plus two calendar months is on or before the date of the run.
The date comes from the current `exam_session_id`, through `exam_session.exam_date_id`.
Both admission and queue registrations qualify, including legacy registrations without an
identity. Associated login links and draft education data are deleted with the registration.
Change events remain as historical records. The first run also processes existing overdue registrations.

An exam on 31 December becomes eligible on 28 February (29 February in a leap year).
The comparison adds months to the exam date; subtracting months from today's date is not
equivalent at month ends. Registration creation and expiry timestamps do not affect eligibility.

## Schedule and limits

- Daily at **02:15**, with ShedLock name `abandonedRegistrationCleanup`.
- `app.v2.enabled` is checked inside the lock on every run. When it is `false`, the run takes
  the lock and returns without deleting anything, so `ScheduledTaskMonitor` still sees the task run.
- `app.scheduling.abandoned-registration-cleanup.enabled` is `true` in the application and
  `false` in the PostgreSQL test profile. Override it to `false` to disable the job.
  The Spring environment-variable equivalent is
  `APP_SCHEDULING_ABANDONEDREGISTRATIONCLEANUP_ENABLED`.
- Each transaction inspects at most 100 registrations, with a 30-second transaction timeout.
  At most 100 batches start per run, and no new batch starts after four minutes. ShedLock lasts at most ten minutes.
- Selection uses ordinary reads, with no explicit `FOR UPDATE`, `FOR SHARE` or `LOCK TABLE`.
  Draft references do not exclude registrations. Each run starts again at the beginning.

Each batch commits independently. It deletes registration login links, legacy login links,
and draft education data first, then deletes registrations while rechecking state, form and exam
date. If any selected registration is no longer eligible, the entire batch rolls back, restoring
its draft data too. The registration delete returns the identities actually released; identity
deletion checks remaining references in a separate statement in the same transaction. Normal
PostgreSQL write and foreign-key locks still apply, subject to the transaction timeout.
ShedLock coordinates scheduler instances, not application rows.

A concurrent reference or an unhandled foreign key can also prevent deletion. The whole batch
then rolls back and the run stops. Earlier batches remain committed; the next daily run retries
remaining work. Repeated failures and run summaries that report the run limit require investigation.

## Related records

For each eligible registration, cleanup explicitly deletes:

- `registration_login_link` and legacy `login_link`, including expired and soft-deleted links.
- `free_attachment`, `free_comment` and `free_supplement_req` rows belonging to its
  `free_registration` records, when those tables exist.
- Its `free_registration` records, followed by the registration itself.

The three education support tables have Java models but are absent from both checked repositories'
bootstrap/migration definitions. Cleanup checks their presence and uses their modeled
`free_registration_id` relationship. Validate the deployed definitions before rollout. Deleting
attachment database rows does not remove externally stored files: the model contains a storage key,
but this backend has no corresponding file-deletion integration. External file retention is separate.

This change does not add cascading deletes. Payment links, payments, tickets, evaluations and
quarantine reviews retain their existing foreign keys. Unexpected references from these tables
cause batch rollback, not automatic deletion. Transfer history and quarantine/review flags do
not independently exclude an otherwise eligible registration.

Only identities belonging to registrations actually deleted are considered for deletion.
An identity is preserved while any registration, registration login link or registration
payment link still references it. Shared person and participant records remain untouched.

The migration `2026-12-18-protect-free-registration-parent` adds a foreign key from
`free_registration.registration_id` to `registration.id`, preventing concurrent draft writes
from creating orphans. `NOT VALID` leaves pre-existing orphans unchanged.

This phase does not remove email-only forms, `{}`, JSON `null`, submitted/completed/cancelled/expired
registrations, unrelated orphan identities, person/participant records, stored emails or email
attachments. Opening an email login link writes an email-only form before submission, so such
abandoned attempts remain outside this phase.

## Historical events and statistics

The new migration `2026-12-21-preserve-registration-history-after-cleanup` drops only the
`registration_change_event.registration_id` foreign key, handling both Liquibase and legacy
Ragtime constraint names. The required column, original IDs, event rows, session foreign keys
and indexes remain unchanged. The registration ID becomes a historical identifier, not a
requirement for the live registration to survive. No cleanup event is appended.

This is a global relationship change: event inserts no longer get a database-level check for a
live registration, and any registration deletion can leave its history behind. Java event writers
populate IDs from registrations they are processing. The JPA event entity already uses a scalar
`long`, so reading historical events does not load a missing registration. No Java read path was
found that joins events to live registrations.

The legacy statistics query `select-unprocessed-change-events-for-exam-session` reads event
snapshots directly. Its reducer uses event type, session, kind and timestamp, not the live parent.
The legacy `exam_session_statistics.last_processed_event_id` foreign key remains valid because
events are preserved. The Java report counts `COMPLETED` registrations and reads stored peaks;
deleting `STARTED` drafts leaves those report values unchanged.

The legacy statistics initializer counts live registrations, including `STARTED`. A first-time
baseline created after deletion cannot include deleted drafts. The normal legacy sync window
ends one day after the exam, before this cleanup becomes eligible. Existing snapshots are retained;
rebuilding history from live registrations alone is not supported. External reporting queries
were not available for inspection and must not inner-join historical events to deleted registrations.

Migration rollback re-adds the event foreign key as `NOT VALID`, preserving events whose parents
were already deleted. It re-enables checks for future writes/deletes; it cannot restore deleted drafts.

## Before enabling in an environment

1. Deploy with the cleanup property overridden to `false` while reviewing the backlog.
2. Run [the read-only preflight script](yki-abandoned-registration-cleanup-preflight.sql)
   using `psql -X -v ON_ERROR_STOP=1 "$YKI_DATABASE_URL" -f docs/yki-abandoned-registration-cleanup-preflight.sql`
   with the environment's usual database connection. The script prints counts and schema
   information, not names, addresses, form contents or link codes.
3. Compare the deployed foreign keys with the dependency handling above. Investigate
   additional references and unexpected historical data before enabling deletion. The repository's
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

Batch logs include deleted registrations and identities, identities retained in that batch,
and skipped candidates (zero for a committed batch: changed eligibility rolls back the batch).
An identity shared across batches may be retained in one batch and deleted later.

Failures use `[ERROR_SCHEDULED_TASK]`. The run summary says when the run stopped at its
batch or time limit, meaning work may remain for the next night.
No forms, email addresses or link codes are logged by cleanup.

`ScheduledTaskMonitor` checks this job whenever the cleanup property is enabled, regardless of V2. Its maximum age is 26 hours,
allowing for the 25-hour autumn DST day. A missing lock row has a 26-hour startup grace
period for the first scheduled run. Existing stale lock rows are checked immediately.
ShedLock age records execution attempts, not successful completion; inspect failure logs too.

## Verification

From `backend/yki`, run `./mvnw verify` with Docker available. In a Git worktree set
`GIT_WORK_TREE` to the worktree root and use `-Dmaven.gitcommitid.nativegit=true` for the
metadata plugin. PostgreSQL tests cover calendar
boundaries, exact form/state scope, draft and education-child deletion, unchanged historical events,
JPA event reads after deletion, the legacy statistics cursor/query, existing report figures, both
migration constraint names, batch progression, shared identities and rollback. Concurrent-writer
tests verify ordinary selection, eligibility rechecks, and restoration of draft data after a
concurrent submission, form/date change or newly added reference. Scheduler tests cover
enablement, the V2 check, bounded runs, retry after failure and monitoring thresholds.
