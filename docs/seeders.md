# Database seeders

Per-module, replayable data seeders driven by a small CLI. Schema stays
Liquibase's job (see `docs/liquibase-notes.md`); seeders only touch data.

## Concepts

- A **seeder** lives in its module under `adapter/out/persistence/seeders/`,
  implements `org.plantaludum.common.seeder.Seeder`, and is a Spring bean. It has
  an `up()` / `down()`, a `type` (`DEV` fake data or `PROD` reference data), and
  an `order` (lower runs first; reversed on `down`).
- Identity is `module:name`, e.g. `quiz:demo-quizzes`.
- Applied seeders are tracked in the `seeder_history` table, so `up` skips
  already-applied seeders and `status` shows applied vs pending.

## CLI

Prerequisite: the target Postgres is running and migrated
(`mvn -N liquibase:update`, or the `dev/` docker-compose stack).

```
./seed status                         # list dev seeders, applied vs pending
./seed up                             # apply pending DEV seeders (default type)
./seed up --type prod                 # apply PROD seeders
./seed up --only quiz:demo-quizzes    # just one
./seed up --dry-run                   # show the plan, change nothing
./seed replay quiz:demo-quizzes       # down then up a single seeder
./seed down                           # revert applied DEV seeders
```

By default the Spring Boot banner and startup logs are hidden so the CLI prints
only seeder output. Add `-v` (or `--verbose`) to any invocation to see the full
boot logs:

```
./seed -v status
./seed up -v --only quiz:demo-quizzes
```

## Interactive shell

`./seed shell` opens an interactive prompt (JLine). Type `up`, `down`,
`replay <id>`, or `status`; press TAB to complete command names, options, and —
for `replay` — the available seeder ids. `exit` or Ctrl-D leaves the shell.

```
./seed shell
seed> replay <TAB>        # completes: quiz:demo-quizzes
seed> status
seed> exit
```

## Adding a seeder

Create a `<Thing>Seeder` class in your module's
`adapter/out/persistence/seeders/` package implementing `Seeder`. Inject the
module's repositories / `JdbcAggregateOperations` (and the shared `Faker` bean
for DEV data). `up()` builds valid data — either straight as entities or via the
module's domain factories/workflows when invariant enforcement matters; make
`down()` remove exactly what `up()` created (deterministic ids help). Reference
other modules only through their `*-api` contracts.

## See also

- `docs/enrichment.md` — `./enrich` maintenance CLI (media backfill, licence
  repair, French vernacular names), its anti-retry guards and the read-path
  vernacular top-up. Seeders create data; `./enrich` repairs data already in
  the database.

