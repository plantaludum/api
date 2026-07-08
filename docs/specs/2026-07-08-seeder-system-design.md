# Database seeder system

Date: 2026-07-08

## Context

The project uses Liquibase for **schema** migrations and Spring Data JDBC
(`JdbcAggregateOperations` + `CrudRepository`) for persistence. There is no way
today to populate the database with data — neither realistic fake data for local
development nor fixed reference data needed in production.

This design adds a **seeder system**: per-module, replayable data seeders driven
by a small CLI. It deliberately keeps schema (Liquibase's job) and data
(seeders' job) separate.

There is no established "seeder framework" in the Kotlin/Java ecosystem the way
Rails/Laravel have one, so the seeder abstraction itself is a small custom SPI.
The only third-party libraries are for the CLI (Picocli) and fake-data
generation (kotlin-faker).

## Goals

- Each module / bounded context (`user`, `quiz`, `taxon`, …) can define its own
  seeders, co-located with its persistence code.
- Run (`up`) and drop (`down`) seeders from a CLI.
- Replay a single seeder from the CLI.
- Two seeder types: `DEV` (fake data) and `PROD` (fixed reference data).
- Fake-data generation for `DEV` seeders.
- Every seeder has an `up()` and a `down()`.
- Use Spring Data JDBC for persistence.

## Non-goals (YAGNI)

- A dedicated `seeder` Maven module — orchestration lives in `server`, the
  existing composition root (see "Why not a separate module").
- A global seeder that drives other modules through their public APIs (see "Why
  not a global API-driven seeder").
- A seeder dependency graph — ordering is a plain integer.
- Auto-running `PROD` seeders on application boot — CLI-only for now.
- Checksums / drift detection on seeder history — just applied/pending.

## Architecture

Three layers, mirroring the existing ports/adapters split so ArchUnit stays
green:

| Where | What |
|---|---|
| **`common`** (`org.plantaludum.common.seeder`) | The SPI every module implements: `Seeder` interface, `SeederType` enum, and a shared `Faker` bean (kotlin-faker, `Locale("fr")`). |
| **each module** (`adapter/out/persistence/seeders/`) | Concrete `Seeder` beans, picked up by the module's existing `@ComponentScan`. They use their own module's domain factories, repositories, and `JdbcAggregateOperations`. |
| **`server`** (composition root) | `SeederRunner`, the `seeder_history` table + repository, and the Picocli commands. `server` already depends on every module, so it collects every `Seeder` bean. |

### Why not a separate `seeder` module

A dedicated module would have to depend on every bounded-context module to
collect their `Seeder` beans, making it a **second composition root** that
re-assembles the whole module context — duplicating what `server` already does
legitimately. `server` is the single place allowed to see all modules, so the
orchestration classes belong there. A separate module only earns its place if
the seeder CLI must ship as a **standalone jar deployed separately from the
API** — not a current requirement.

### Why not a global API-driven seeder

Because each seeder lives **inside its owning module**, it already has that
module's **domain factories** and repositories. It constructs valid domain
objects (invariants enforced by the domain constructors, per `AGENTS.md`) and
persists them — correctness **without** routing through web/security/workflow
layers. A global seeder driving modules through their public APIs would
re-expose creation endpoints and couple modules purely for seeding: all cost,
little gain.

Two consequences baked into the design:

- A seeder that wants full validation can inject and call **its own module's
  workflow bean** — it is inside the module, so that is free. Use it for `PROD`
  reference data where correctness is critical.
- **Cross-module references** (a quiz seeder needing users) go through the
  published **`*-api` contract** (`ModuleApiRegistry` / `LocalXApi` pattern),
  never another module's persistence. This is the architecture's blessed
  cross-module channel, so no boundary is broken.

## The SPI (`common`)

```kotlin
package org.plantaludum.common.seeder

enum class SeederType { DEV, PROD }

interface Seeder {
    val module: String          // "quiz"
    val name: String            // "demo-quizzes"
    val type: SeederType
    val order: Int              // lower runs first; cross-module FK ordering
    fun up()                    // insert data
    fun down()                  // remove what up() created

    /** Identity, e.g. "quiz:demo-quizzes". */
    val id: String get() = "$module:$name"
}
```

- Plain (non-suspend) blocking functions — a CLI thread, no coroutines needed.
- `up()`/`down()` may **throw**. This is the framework boundary, so throwing
  (rather than Arrow `Either`) is deliberate and idiomatic here; the runner
  wraps each call in a transaction and reports failures.
- A shared `Faker` Spring bean (`faker { fakerConfig { locale = "fr" } }`) is
  exposed from `common` so any `DEV` seeder injects the same French-locale
  generator.

### Naming convention

- One seeder per file, in the module's `adapter/out/persistence/seeders/`.
- Class named `<Thing>Seeder` — e.g. `DemoQuizzesSeeder` (DEV),
  `DefaultQuizCategoriesSeeder` (PROD). `type` is a property, not baked into the
  name.
- Identity `module:kebab-name` → `quiz:demo-quizzes`.
- If a module grows many seeders, split into `seeders/dev/` and `seeders/prod/`
  subpackages — not before.
- One ArchUnit rule (in the owning module's arch tests): classes residing in a
  `..seeders..` package must implement `Seeder` and have a name ending in
  `Seeder`.

## State tracking (`server`)

A Liquibase-owned table records what has been applied:

```
seeder_history(
    id         varchar primary key,   -- "quiz:demo-quizzes"
    type       varchar not null,      -- DEV | PROD
    applied_at timestamp not null
)
```

Added as a new changelog `db/changelog/seeder/db.changelog-seeder.yaml`,
included from the master changelog. Schema stays Liquibase's responsibility;
seeders only ever touch **data**.

`SeederHistoryEntity` + `SeederHistoryRepository` (`CrudRepository`) live in
`server`.

## Orchestration — `SeederRunner` (`server`)

Injects `List<Seeder>` (all module beans), the history repository, and a
`TransactionTemplate`. Each seeder call runs in its own transaction so a failure
rolls back cleanly.

| Method | Behaviour |
|---|---|
| `up(type)` | Run each **not-yet-applied** seeder of `type`, ascending `order`; insert a history row per success. |
| `down(type)` | Reverse `order`; run `down()` for **applied** seeders of `type`; delete the history row. |
| `replay(id)` | For one seeder: `down()` then `up()`, re-stamping its history row. |
| `status(type)` | Report applied vs pending for `type`. |

`--dry-run` prints the plan (which seeders would run, in which order) without
executing.

## CLI — Picocli (`server`)

Dependencies added to **`server`** only: `info.picocli:picocli` +
`info.picocli:picocli-spring-boot-starter`.

`main()` detects a leading `seed` argument, sets
`web-application-type=none`, runs Picocli via the Spring `IFactory` bridge, then
exits. Any other invocation boots the web app normally. One jar, no interactive
shell hijacking normal boot.

```
seed up      [--type dev|prod] [--only quiz:demo-quizzes] [--dry-run]
seed down    [--type dev|prod] [--only ...] [--dry-run]
seed replay  <id>
seed status  [--type dev|prod]
```

`--type` **defaults to `dev`**. `prod` must be requested explicitly, guarding
against accidentally seeding fake data into production.

## `./seed` wrapper (repo root)

A thin bash script so nobody types `java -jar …`: build the server jar if
missing, then `java -jar server/target/*.jar seed "$@"`.

```
./seed up --type dev
./seed replay quiz:demo-quizzes
./seed status
./seed down
```

## Dependencies

- `info.picocli:picocli` + `picocli-spring-boot-starter` → **`server`**.
- `io.github.serpro69:kotlin-faker` → **`common`** (shared `Faker` bean).
  - Trade-off: kotlin-faker then ships in the prod jar too. It is small, and
    scoping it out would cost a dedicated build classifier for no real benefit —
    a conscious call.

## First implementation scope

Prove the whole path end-to-end with the **`quiz`** module as the demo:

1. SPI + `Faker` bean in `common`.
2. `seeder_history` table (Liquibase) + entity/repository + `SeederRunner` in
   `server`.
3. Picocli commands in `server` + `main()` dispatch + `./seed` wrapper.
4. **One `DEV` seeder** (`quiz:demo-quizzes`) using the `Faker` bean and the
   `quiz` domain factories/repositories.
5. ArchUnit rule for the `..seeders..` package in `quiz`'s arch tests.

The `PROD` type stays in the SPI and CLI, but no concrete `PROD` seeder ships in
this first slice — the demo proves the path with `DEV` only. `PROD` seeders (and
other modules' seeders) follow the same shape later — out of scope here.

## Testing

One integration test (Testcontainers Postgres, matching the existing persistence
tests) driving the `quiz:demo-quizzes` `DEV` seeder: run `up(DEV)` → assert rows
created and history stamped; run `down(DEV)` → assert data and history rows
removed; `replay` on the demo seeder → assert it ends applied exactly once.