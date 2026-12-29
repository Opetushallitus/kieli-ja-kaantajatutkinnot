# YKI - Yleiset kielitutkinnot [![YKI](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/yki.yml/badge.svg?branch=dev)](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/yki.yml)

## Frontend

### Build and Run

#### With local backend

```sh
yarn install
yarn yki:start  # Starts Webpack DevServer
```

and the app runs on > <http://localhost:4003/yki/ilmoittautuminen>.

See <https://github.com/Opetushallitus/yki> for details on running the backend.

#### With local proxy

First start the proxy server under `frontend/packages/yki` as

```sh
node proxy.ts
```

Then build and run yki as

```sh
yarn install
yarn yki:start:dev-server  # Starts Webpack DevServer
```

and the app runs on > <http://localhost:4003/yki/ilmoittautuminen>.

### Running tests

End-to-end tests:

```sh
yarn yki:test:cypress
```

Unit and Integration tests

```sh
yarn yki:test:jest
yarn yki:test:jest -- -u  # Regenerate snapshots
```

<<<<<<< HEAD
## Backend

### Email debug API

Saved emails can be viewed in the browser for checking email templates locally. The API exists
only when the backend runs with the `dev` profile:

```sh
cd backend/yki && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Without the profile, the endpoints return 404. They are under `/v2/api/clerk/**`, so log in to
the clerk UI as an admin user first in the same browser.

| Endpoint                                                       | Description                                                                                                                         |
| -------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------- |
| <http://localhost:8083/yki/v2/api/clerk/email-debug>           | The newest 200 emails, newest first: id, created, type, recipient, subject, sent time and error. Each id links to the email's body. |
| `http://localhost:8083/yki/v2/api/clerk/email-debug/{emailId}` | The body of one email rendered as HTML.                                                                                             |

Emails are saved to the `email` table even when sending is disabled (`email.sending-enabled`
defaults to `false`), so emails sent locally, such as registration payment emails, show up in the
list.

## Local payment report demo

The payment report uses database compensation schedules. Liquibase supplies the
confirmed rates; the demo seed below creates only fictional registrations and payments.
Keep `exam-fee`: it is separate customer pricing. The old
`organizer-compensation` configuration is no longer used and can be removed from
your local `application-dev.yaml`.

1. Start Docker Desktop and, from the repository root, run
   `KIOS="$PWD" scripts/run-database.sh`. This starts the local `yki-postgres` container.
2. Merge the `exam-fee`, `v2.enabled`, and local session
   cookie settings from the template into your local
   `backend/yki/src/main/resources/application-dev.yaml`. Preserve existing local
   settings rather than overwriting the file.
3. Start the backend with the dev profile:
   `(cd backend/yki && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev)`.
   Wait for startup and Liquibase migrations to complete.
4. Run `bash scripts/seed-yki-payment-report-demo.sh` from the repository root. This
   writes five fictional registrations with forms and payments to the local Docker
   database for the bundled test organizer, visible in both the participant list and
   payment report. The printed exam date is in the previous calendar month
   at the time the script runs. It fails without making changes if those demo persons
   already exist. It does not create or replace compensation schedules; the old
   `--rates-only` option is no longer needed.
5. Start the clerk frontend against the backend using
   `KIOS="$PWD" scripts/run-frontend-clerk-no-msw.sh`. This sets the clerk package's
   `.env` to disable MSW. Open `http://localhost:4004/yki/v2/virkailija/maksuraportti`
   and download the report with a date range including the printed exam date.

The clerk endpoints require a test CAS account with the YKI administrator role.
Sign in through the local backend before using the frontend. If a browser previously
used MSW, a private window avoids an existing mock service worker.
The backend also needs access to the configured organisation service for organiser
names. Use only a local development database and fictional data for demonstrations.

### Organiser payment report

On an organiser's exam-session page, **Lataa maksuraportti** downloads the payment
report for that session only, alongside the unchanged participant export. The
user must have access to the organisation, and the session must belong to it.
The clerk-wide report remains restricted to administrators.

Both reports include `COMPLETED` and `PAID_AND_CANCELLED` registrations. Eligible
free registrations are included with zero compensation. They count towards the
summary's registration count but do not increase its euro total. Rows are grouped
by person and session, with subtests in separate columns and compensation counted
once per registration, even when it has multiple payment records. Separate partial
registrations remain on one row even when their statuses differ.
Both reports show `COMPLETED` as `Maksanut` and `PAID_AND_CANCELLED` as
`Maksanut ja Peruttu`, including free registrations. Statuses are comma-separated,
with one value per registration, including repeated statuses.

The clerk report keeps all columns, with comma-separated payment timestamps and
references when there are multiple payments. The organiser report omits payment
timestamps, payment references and free-registration source and education columns.
Free-registration education flags remain single values, not comma-separated lists.
Eligibility covers both subtests in a partial exam session: both registrations are
free, or both are paid.

### Compensation schedules

`organizer_compensation_schedule.effective_from` selects the set of rates for an
exam date: use the latest schedule on or before that date. The earliest schedule
also covers older exam dates. Payment timestamps and original transferred exam
dates do not affect this selection. One report can use several schedules, and its
summary adds the resulting registration amounts.

Each schedule has a complete set of rows in `organizer_compensation_rate`, one
for each level (`PERUS`, `KESKI`, `YLIN`), shared by all exam languages. Each row has
`full_exam`, `read`, `listen`, `write`, and `speak` amounts in euros (two decimal
places, nonnegative). Full exams use `full_exam`; partial exams use the selected
subtest amounts, adding both for `ALL_PARTS`. Rates may differ by level, not language.

The initial schedule is effective from **2026-12-08**. Its confirmed amounts, in euros, are:

| Level | Full exam | Read | Listen | Write | Speak |
| --- | ---: | ---: | ---: | ---: | ---: |
| PERUS | 91.00 | 16.00 | 16.00 | 26.00 | 32.00 |
| KESKI | 80.00 | 14.00 | 14.00 | 23.00 | 28.00 |
| YLIN | 121.00 | 22.00 | 22.00 | 35.00 | 42.00 |

The full-exam rate is independent of the sum of the subtest rates.
There is no rate editor or scheduled job; rate changes use Liquibase data changeSets.
For future changes, add a new schedule and its complete rate set; do not overwrite
earlier schedules if historical reports must keep their amounts. The application
loads schedules once per report, not once per registration, and does not cache them
between reports.

A missing schedule or missing level row in the applicable schedule stops
the download with `paymentReportCompensationMissing`. It never uses zero or an
older schedule to hide missing rates. Empty reports and free-only reports need no
rates; free registrations still have zero compensation.

### Deploying payment reports

The migration from language-specific rates keeps one row per schedule and level
when all five amounts agree across languages. If they differ, the migration stops
before changing the rates; confirm and reconcile those amounts before retrying.
The original table-creation changeSet is retained unchanged for databases that
already applied it.

The initial rates are supplied by Liquibase, so no separate rate seeding is needed
in dev or production. Local databases seeded with fictional rates by earlier
versions of the demo script must have those demo schedules removed before applying
the initial rate migration. Do not remove real compensation schedules.

A rollback to the application from before this feature leaves unused compensation
tables. Earlier feature builds that expect `language_code` in the rate table are
not compatible with the new schema. Deploy the backend before the frontend (or
together): the new frontend sends organizer filters and calls a new
organiser endpoint, neither of which the old backend supports. After deployment,
check a paid report against the confirmed rates and check an organiser export for
the intended session. The report now filters by exam date rather than payment date,
so its totals are not directly comparable to the old payment-period report.

## Localizations

### Frontend localizations

I18next is used as an internationalization framework. Localizations are stored in JSON files in public/i18n directory and committed to git.

For inspection and modification by OPH clerks, it's possible to create an excel sheet in the application directory as shown below:

&nbsp;

#### JSON to XLSX

```sh
npx i18n-json-to-xlsx-converter --convert public/i18n/fi-FI/public.json
```

#### XLSX to JSON

```sh
npx i18n-json-to-xlsx-converter --convert public.xlsx
```
