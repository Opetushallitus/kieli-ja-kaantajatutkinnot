# Kieli- ja kääntäjätutkinnot

[![AKR](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/akr.yml/badge.svg?branch=dev)](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/akr.yml)
[![OTR](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/otr.yml/badge.svg?branch=dev)](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/otr.yml)
[![VKT](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/vkt.yml/badge.svg?branch=dev)](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/vkt.yml)
[![YKI](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/yki.yml/badge.svg?branch=dev)](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/yki.yml)
[![Shared Frontend](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/shared_frontend.yml/badge.svg?branch=dev)](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/actions/workflows/shared_frontend.yml)

This mono-repo contains the language and translator services of the Finnish National Agency for Education.

## Technologies

- Maven 3.1+
- JDK 17
- PostgreSQL 14.7 (For example with OSX with Homebrew: `brew install postgresql@14`)
- node v20.9.0
- yarn 4.0.1 (to enable it, run the following command: `corepack enable`)

&nbsp;

## Services

Below are listed the OPH services which are a part of this mono-repo.

- [AKR](./docs/akr.md)
- [OTR](./docs/otr.md)
- [VKT](./docs/vkt.md)
- [YKI](./docs/yki.md)
- [kitu](./docs/kitu.md).

In addition, the shared frontend content can be found [here](./docs/shared_frontend.md).

&nbsp;

## Development setup initialisation

Make sure you have listed technologies installed on your machine.

### AI tools

* To run claude on sandboxed environment, see: `sbx/`.


For the development you need to add tokens for the sandbox (don't worry, claude won't have access to see them)

- `GITHUB_REGISTRY_TOKEN`, for the @opetushallitus npm packages. It is the same token as in [Frontend](#frontend).
- `GH_TOKEN`, for Claude to read GitHub. Do not use your normal token: it can write. Create a token for Claude only:
  1. Open https://github.com/settings/personal-access-tokens
  2. Generate new token
  3. Token name and expiration: your choice
  4. Repository access: Public repositories (read-only). Opetushallitus owns its repositories, so a personal token cannot select them.
  5. Generate token

Claude commits in its own clone inside the sandbox. The token cannot push, so you push. To get Claude's commits on your machine: `git fetch sandbox-<sandbox name>`.

### Database

- This project is still dependent on https://github.com/Opetushallitus/yki

1. git clone https://github.com/Opetushallitus/yki
2. Follow it's `README.md` to setup it's environment

### Backend with IntelliJ IDEA

1. Open the repository with Idea
2. To run a service, open a service folder under `backend` - folder, that you want to run
3. Right-click `pom.xml` -> `Add as maven project`

Also make sure you set dev profile for local development. You can use `application-dev.yaml` for local configuration overrides.

At the time of writing Java 21 is current version in use.

#### Github maven authentication

To read packages from github maven repository you need to enable token authentication from maven settings file:

~/.m2/settings.xml

```xml
<settings xmlns="http://maven.apache.org/SETTINGS/1.0.0"
          xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
          xsi:schemaLocation="http://maven.apache.org/SETTINGS/1.0.0
                      http://maven.apache.org/xsd/settings-1.0.0.xsd">

    <activeProfiles>
        <activeProfile>github</activeProfile>
    </activeProfiles>

    <profiles>
        <profile>
            <id>github</id>
            <repositories>
                <repository>
                    <id>oph-github-packages</id>
                    <url>https://maven.pkg.github.com/Opetushallitus/packages</url>
                    <snapshots>
                        <enabled>true</enabled>
                    </snapshots>
                    <releases>
                        <enabled>true</enabled>
                    </releases>
                </repository>
            </repositories>
        </profile>
    </profiles>

    <servers>
        <server>
            <id>oph-github-packages</id>
            <username>github-username</username>
            <password>ghp_TOKEN_CLASSIC</password>
        </server>
    </servers>
</settings>
```

&nbsp;

### Frontend

Add your `ghp_TOKEN_CLASSIC` to your .bashrc/.zshrc - file:

```sh
# Change your token to the actual token
echo "export GITHUB_REGISTRY_TOKEN=ghp_TOKEN_CLASSIC" >> ~/.zshrc
```

To run the frontend

```sh
cd frontend
yarn
yarn run yki:start:dev-server
```

## Local development with tmuxinator

[tmux](https://github.com/tmux/tmux) and [tmuxinator](https://github.com/tmuxinator/tmuxinator) are optional. Install them (e.g. with Homebrew):

```sh
brew install tmux
gem install tmuxinator
```

Start the YKI clerk environment (uses MSW mock by default):

```sh
scripts/run-local-env.sh
```

To connect to a real backend instead of MSW:

```sh
scripts/run-local-env.sh --no-msw
```

When using `--no-msw`, start the backend separately:

```sh
cd backend/yki && ./mvnw spring-boot:run
# or run fi.oph.yki.YkiApplication in IntelliJ debugger
```

To stop, run from within the tmux session:

```sh
scripts/stop-tmux.sh
# or gracefully, waiting N seconds before killing:
scripts/stop-tmux.sh --gracefully=3
```

## Development

Create and start database, backend, and frontend containers for a specific application:

```sh
docker-compose -f docker-compose-<app>.yml up
```

Or

Start up a certain service of an application:

```sh
docker-compose up frontend | backend | postgres
```

To disable default Spring Security configurations, create the following environment variable and restart the containers:

```sh
export AKR_UNSECURE=true
docker-compose -f docker-compose-<app>.yml up
```

In case of errors, clean cache and recreate volumes:

```sh
docker-compose -f docker-compose-<app>.yml down
docker-compose -f docker-compose-<app>.yml up --build --force-recreate --renew-anon-volumes
```

After starting the services, the frontend runs on > <http://localhost:4000>

## Deployment

Deployments are created automatically when a new push is done into `dev` branch. To create a new deployment from other branches use `[deploy]` in the commit messages.

```sh

For example:

AKR(Frontend): Added new translations [deploy]
```

&nbsp;

## Frontend conventions

### Visual Studio Code

The project uses the shared workspace configs. In order to keep code clean and easily maintainable please use the following VS Code Extensions.

- [eslint](https://marketplace.visualstudio.com/items?itemName=dbaeumer.vscode-eslint)
- [prettier](https://marketplace.visualstudio.com/items?itemName=esbenp.prettier-vscode)
- [stylelint](https://marketplace.visualstudio.com/items?itemName=stylelint.vscode-stylelint)
- [sort-json](https://marketplace.visualstudio.com/items?itemName=richie5um2.vscode-sort-json)

To reformat all frontend files for a certain application, run:

```sh
yarn <app>:format:write
```

&nbsp;

## Backend conventions

### Styling

[Prettier Java](https://github.com/HubSpot/prettier-maven-plugin) is used as a code formatter. It enforces a consistent style by parsing your code and re-printing it with its own rules.

To reformat all Java files in a project, run:

```sh
mvn validate
```

CI/CD validates that the files are formatted properly.

&nbsp;

### Organizing imports

If you are using an IDE such as IntelliJ, you might want to configure it to organize imports.

For IntelliJ, you can use the following configurations:

`ìmport *` is disabled:
Code Style -> Java -> Imports:

```text
Class count to use import with '*': 999
Names count to use static import with '*': 999
```

&nbsp;

### Non-final parameters and variables

If you are using IntelliJ, you might want to configure it to warn for non-final parameters and variables.

`Preferences/Settings > Editor > Inspections > Java > Code style issues > Local variable or parameter can be final`

&nbsp;

## Debugging

### Show generated SQL in Spring

Add this to application-dev.yaml

```yml
logging:
  level:
    org.hibernate.sql: DEBUG
    org.hibernate.type: trace

spring:
  jpa:
    properties:
      hibernate:
        show_sql: true
        use_sql_comments: true
        format_sql: true
```

## Git conventions

### Commit message conventions

To create a useful revision history the guidelines of [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/) are broadly followed.

A commit message should be structured as follows:

```sh

service(scope): <description>

service:     AKR, VKT, OTR, YKI, and SHARED
scope:       Frontend, Backend, Docs, Infra
description: Informal description

For example:

AKR(Frontend): Added new translations
```

Consider writing a detailed commit body when the change is extensive or the reasons behind it are intricate.

### Branching naming conventions

Jira ticket numbers are used as branch names with possible suffix indicating what the branch is for.

Used prefixes are `feature`, and `hotfix`. Below are some examples.

```sh
feature/<ticket-number>         ---->   feature/OPHAKRKEH-250
hotfix/<service-name>           ---->   hotfix/akr
```

### GitHub conventions

Ensure the ticket number is included in the pull request title. This enables the association of a commit with its corresponding Jira ticket.

Merging pull requests:

- "Create a merge commit" and "Squash and merge": These options preserve a reference to the pull request and its associated branch.
- "Rebase and Merge": If you choose this option, make sure that commit messages explicitly mention the relevant ticket number.

### Releases

Production releases for different applications are marked with tags. For example for AKR, tags are named as `AKR-ga-1234` where `ga-1234` stands for the Github Action workflow number. The name of the tag also matches the name of the release in Jira.

In order to create a new release for example for AKR, check the commit ID of the build to be released, hard reset your local repository to that commit, create tag

```sh
git tag AKR-ga-1234
```

and push the tag to remote repository

```sh
git push origin AKR-ga-1234
```

## Security

### Vulnerabilities

Vulnerabilities in dependencies used by the applications are scanned daily with [Trivy](https://trivy.dev/latest/ecosystem/cicd/#trivy-action-official).
The scan is performed only against the default branch of the repository.

Results of the scan are uploaded to the GitHub Security tab and are found under the section [Code scanning](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/security/code-scanning). The results are only available to GitHub users belonging to the Opetushallitus organization.

Also check [Dependabot alerts](https://github.com/Opetushallitus/kieli-ja-kaantajatutkinnot/security/dependabot)
and run `yarn npm audit --all --recursive` from `frontend`. The scheduled Trivy scan includes development
dependencies, but unresolved Maven dependency versions can limit its transitive dependency coverage.

### Updating frontend dependencies for security fixes

Run these commands from `frontend`, using the Yarn version configured by the project.
The frontend workspaces share `frontend/yarn.lock`, so an update can affect multiple applications (AKR, OTR, VKT, YKI/public and YKI/clerk).

1. Check the alert's affected versions and patched version, then inspect the dependency path and current audit:

   ```sh
   cd frontend
   yarn why -R proxy-addr
   yarn npm audit --all --recursive
   ```

2. Update the affected package with Yarn. For a transitive dependency, such as `proxy-addr`:

   ```sh
   yarn up -R proxy-addr --mode=update-lockfile
   ```

   For a direct dependency declared in `package.json`, update its declared requirement too. For example:

   ```sh
   yarn up 'axios@^1.20.0' --mode=update-lockfile
   ```

   Prefer updates within the existing dependency ranges. If those ranges exclude the patched version,
   upgrade the parent dependency to a release that supports it.

   Treat `package.json` `resolutions` overrides as a last resort.
   The remaining override is:
   - `react-is`: matches React 18 for [Material UI compatibility](https://mui.com/material-ui/getting-started/installation/#react-18-and-below).

   `node-gyp` currently requires `tar` 7. The lockfile uses the available 7.5.24 patch, but additional
   advisories require `tar` 8. Do not force that major version with a resolution: it removes the Node.js
   stream API used by `node-gyp` to extract downloaded headers. Recheck upstream `node-gyp` support
   when addressing these remaining development dependency alerts.

3. Verify the resolved versions:

   ```sh
   yarn why -R proxy-addr
   ```

4. Install the updated dependencies, review the diff, and run the affected applications' checks before merging:

   ```sh
   yarn install --immutable
   ```

   Run tests and verify apps still work locally. If good, create PR
