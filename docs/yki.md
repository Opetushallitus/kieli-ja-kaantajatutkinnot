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

## Local payment report demo

The payment report currently uses the example `organizer-compensation` values in
`backend/yki/src/main/resources/application-dev.template`, not a database rate schedule.
These are fictional amounts and must not be presented as confirmed compensation rates.
Keep `exam-fee` too: it is separate customer pricing.

1. Start Docker Desktop and, from the repository root, run
   `KIOS="$PWD" scripts/run-database.sh`. This starts the local `yki-postgres` container.
2. Merge the `exam-fee`, `organizer-compensation`, `v2.enabled`, and local session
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
   already exist.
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
once per registration, even when it has multiple payment records. Registrations for
the same person and session are on separate rows when their statuses differ.
Both reports show `COMPLETED` as `Maksanut` and `PAID_AND_CANCELLED` as
`Maksanut ja Peruttu`, including free registrations.

The payment timestamp and payment reference are included only in the clerk report.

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
