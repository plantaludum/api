# Suggested Commands

Run from repo root. User's shell is **fish** on macOS (Darwin) — beware glob quirks
(`settings.gradle*` errors in fish when no match; quote globs or use a real match).

## Build / test
- `mvn test` — full test suite.
- `mvn -pl <module> test` — targeted, e.g. `mvn -pl quiz test`, `mvn -pl server test`.
  (`-am` also builds required upstream modules.)
- `mvn -pl server -am package -DskipTests` — build the runnable server jar
  (`server/target/server-*.jar`).

## Database (Liquibase + dev infra)
- Dev stack: `docker compose -f dev/docker-compose.yaml up -d` (postgres:5455, keycloak:8095).
  Needs env vars: POSTGRES_DB/USER/PASSWORD, KEYCLOAK_DB, KEYCLOAK_ADMIN(+_PASSWORD).
- `mvn -pl server liquibase:update` — apply schema migrations.

## Seeders (data, not schema — see docs/seeders.md)
`./seed <cmd>` — wrapper that builds the server jar if missing, then runs its `seed` subcommand.
- `./seed status` — applied vs pending (DEV type by default)
- `./seed up` / `./seed up --type prod` / `./seed up --only quiz:demo-quizzes` / `./seed up --dry-run`
- `./seed replay <module:name>` — down then up one seeder
- `./seed down` — revert applied DEV seeders
- `./seed shell` — interactive JLine prompt (TAB completion)
- add `-v`/`--verbose` to see full Spring boot logs (hidden by default)

## SDK (separate Gradle project in sdk/)
Uses `./sdk/gradlew` + openapi-generator; published via `.github/workflows/sdk-publish.yml`.
