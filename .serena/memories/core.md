# Core

Plantaludum API — Kotlin/Spring Boot **modular monolith** ("modulith"): hexagonal
architecture + DDD + CQRS + functional (Arrow) style. Root build is **Maven**
(multi-module), despite Serena detecting only Kotlin. See `mem:tech_stack`,
`mem:conventions`, `mem:suggested_commands`, `mem:task_completion`.

## Modules (pom.xml `<modules>`)
Bounded contexts each ship as a pair: an **impl** module + a **`-api`** contract module.
- `common` — shared kernel (`org.plantaludum.common.*`): Arrow/Raise helpers, pagination,
  errors, security/auth, seeder framework, web, types, coroutine ext.
- `server` — composes the app, wires all contexts, holds Liquibase changelogs
  (`server/src/main/resources/db/changelog`), the seeder CLI runner, and integration tests.
- Contexts: `user`+`user-api`, `taxon`+`taxon-api`, `observation`+`observation-api`,
  `quiz`+`quiz-api`. (AGENTS.md's `booking`/`payment` are template placeholders, not real.)

An impl module depends on `common` + its own `-api`. `-api` modules expose only
contracts (mostly `application/port/in`). **Never** import another context's impl.

## Package layout (base `org.plantaludum.base.<context>`, e.g. `...base.quiz`)
- `domain` — pure model (ADTs, value classes, sealed hierarchies); no framework/app deps.
  Larger contexts split by subdomain (e.g. quiz: `domain/game`, `domain/like`, `domain/progression`).
- `application/workflows` — use-case orchestration units (main entry points)
- `application/port/in`, `application/port/out`, `application/mappers`, optional `application/service`
- `adapter/in/web/api/v1` (controllers), `adapter/in/keycloak`
- `adapter/out/persistence` (Spring Data JDBC), `adapter/out/persistence/seeders`,
  `adapter/out/module`, `adapter/out/config`
- `config` — Spring wiring per module

Architectural rules are **enforced by ArchUnit tests** (boundaries + dependency
direction) — preserve/extend them. Dependency direction: domain ← application ← adapter.

## Docs
`AGENTS.md` (authoritative agent guidelines), `docs/modulith.md` (intended architecture;
note it mentions MongoDB but the app actually uses **Postgres + Spring Data JDBC** — doc drift),
`docs/seeders.md`, `docs/liquibase-notes.md`, `docs/roles-and-permissions.md`.
Reference modulith example lives in `.context/`.

## SDK
`sdk/` is a **separate Gradle project** generating an OpenAPI client (CI: `.github/workflows/sdk-publish.yml`).
