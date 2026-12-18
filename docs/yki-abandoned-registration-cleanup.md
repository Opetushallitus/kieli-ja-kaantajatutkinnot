# Abandoned registration cleanup

The YKI Java backend removes registrations whose state is `STARTED`, whose `form` is SQL
`NULL`, and whose exam date plus two calendar months is on or before the run's Helsinki date.
The date comes from the current `exam_session_id`, through `exam_session.exam_date_id`.
Both admission and queue registrations qualify, including legacy registrations without an
identity. Candidates exclude registrations referenced by `registration_login_link`, legacy
`login_link` or `free_registration`. The first run also processes existing overdue registrations.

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
- Each transaction inspects at most 100 registrations, with a 30-second transaction timeout.
  At most 100 batches start per run, and no new batch starts after four minutes. ShedLock lasts at most ten minutes.
- Selection uses ordinary reads, with no explicit `FOR UPDATE`, `FOR SHARE` or `LOCK TABLE`.
  Registrations referenced by those three tables are filtered out before batching and do not
  consume the deletion budget. Each run starts again at the beginning.

Each batch commits independently. The registration delete rechecks eligibility and the same three
references, then returns the identity IDs of registrations actually deleted. Identity deletion
checks for remaining references in a separate statement in the same transaction. Normal
PostgreSQL write and foreign-key locks still apply; deletes may wait for concurrent transactions
subject to the transaction timeout. ShedLock coordinates scheduler instances, not application rows.

A concurrent write can make a candidate ineligible, in which case it is skipped. If a concurrent
reference or a reference from another table prevents a delete, the whole batch rolls back
and the run stops. Earlier batches remain committed; the next daily run retries remaining work.
Repeated failures and run-limit warnings require investigation.

## Related records

Cleanup only deletes `registration` and directly associated `identity` rows. It never deletes,
updates or detaches rows in other tables.

A registration is excluded from cleanup if any row references it from:

- `registration_login_link`
- legacy `login_link`
- `free_registration`

Checks include expired and soft-deleted references. Transfer history and quarantine/review flags
do not independently exclude registrations. Supporting education data remains untouched because
its parent `free_registration` reference already excludes the registration.

Other references, such as payment links, payments, change events, tickets, evaluations or
quarantine reviews, are not checked by the candidate query. Their foreign keys still prevent
deletion: a reference to an otherwise eligible registration fails the entire batch rather than
skipping that registration. Such a failure can recur on subsequent runs until investigated.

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
and candidates skipped when the delete rechecked eligibility/references. Registrations
excluded by the three reference checks during selection are not included in the skipped count; use the preflight script to
count them. An identity shared across batches may be retained in one batch and deleted later.

Failures use `[ERROR_SCHEDULED_TASK]`. Run-limit warnings indicate that work may remain.
No forms, email addresses or link codes are logged by cleanup.

`ScheduledTaskMonitor` checks this job only when both V2 and cleanup are enabled. Its maximum age is 26 hours,
allowing for the 25-hour autumn DST day. A missing lock row has a 26-hour startup grace
period for the first scheduled run. Existing stale lock rows are checked immediately.
ShedLock age records execution attempts, not successful completion; inspect failure logs too.

## Verification

From `backend/yki`, run `./mvnw verify` with Docker available. The PostgreSQL cleanup tests
cover calendar boundaries, exact form/state scope, the three pre-submission reference exclusions,
rollback for other references, deletion despite historical flags, shared identities, statistics,
batch progression and idempotency. Concurrent-writer
tests verify that selection does not block changes and deletion rechecks state, form, exam date
and references, uses the identity returned by the delete, and preserves referential integrity. Scheduler tests cover the Helsinki date, enablement,
bounded runs, retry after failure and monitoring thresholds.
