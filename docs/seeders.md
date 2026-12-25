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

## Operator order on a database

The quiz seeders resolve their species by canonical name in the Catalogue of Life
referential, so the referential must be loaded before them, and the observation
cache needs both:

```
mvn -N liquibase:update                                   # schema, and the purge of the GBIF backbone ids on an existing database
./ingest coldp --path <ColDP directory>                   # taxon referential (docs/ingestion.md)
./seed up                                                 # DEV seeders: demo quizzes and games
./seed up --type prod                                     # PROD seeders: editorial quizzes
./ingest gbif from-zip <download.zip>                     # observation cache (optional)
```

A quiz seeder fails before writing anything when one of its canonical names is
missing from the referential or matches several accepted species, and lists them.

On a database created before the Catalogue of Life referential, the migrations do the whole purge; no
manual command is needed:

- `taxon-4` rebuilds the taxon tables with Catalogue of Life ids (taxa, names,
  ancestors are lost, including hand-written French names);
- `observation-5` empties the observation cache and its refresh state;
- `quiz-7` empties quizzes, quiz species and pins, games and their errors,
  progression and likes, including quizzes created by hand in the app;
- `quiz-8` forgets the three quiz seeders in `seeder_history`, so `./seed up`
  applies them again.

Accounts, profiles and friendships are kept, and so is `user:demo-user-profiles`.

## Interactive shell

`./seed shell` opens an interactive prompt (JLine). Type `up`, `down`,
`replay <id>`, or `status`; press TAB to complete command names, options, and —
for `replay` — the available seeder ids. `exit` or Ctrl-D leaves the shell.

```
./seed shell
seed> replay <TAB>        # completes: quiz:demo-quiz-games, quiz:demo-quizzes, ...
seed> status
seed> exit
```

## Current quiz dataset (DEV)

The quiz module ships three demo seeders that together demonstrate the filter and sort
screens (pagination > 20, `sort=POPULARITY`, `sort=PLANT_COUNT`) and the language ranks of
the feed:

| Id | Type | Order | What it creates |
|---|---|---|---|
| `quiz:demo-quizzes` | DEV | 30 | 30 `GLOBAL` user-registered quizzes, distinct `created_at` (one per hour), 4..10 species each, in French, English, German or without a language |
| `quiz:demo-quiz-games` | DEV | 35 | ~135 games over the first 15 demo quizzes, 5 synthetic players, non-uniform `COMPLETED`/`ABANDONED` distribution, `DISCOVERY` settings on every species of the quiz, no mistakes, written through `UserQuizGameApi` |
| `quiz:editorial-quizzes` | PROD | 40 | 3 `EDITORIAL` official quizzes in French, `language = fra` (also visible as soon as `./seed up --type prod` ran) |

`quiz:demo-quiz-games` writes through the same use case as
`POST /api/v1/quiz-games`, so `quiz_progression` stays coherent. Its `up` and
`down` both delete the games **and** the progression rows of its synthetic
players before (re)creating data, so `./seed replay quiz:demo-quiz-games` is a
regeneration, not an accumulation (an interrupted run writes on its own
connection, outside the runner's transaction).

Each demo game has a fixed id derived from its rank in the run, plays every
species of its quiz twice (`questionCount = 2 × plantCount`) and lists no
mistake: a completed game has every answer right, an abandoned one half of
them. Demo quiz `k` (1 to 15) keeps `16 - k` completed games, so the order by
popularity is quizzes 1 to 15. After the `quiz-10-games-without-score`
migration, which empties the game tables, replay this seeder to get the demo
games back.

Editorial quizzes receive games only when the PROD seed already ran in that
database; the demo data does not depend on it.

### Quiz languages

The language of a demo quiz follows its index, in a cycle of seven: French, English,
German, French, English, German, no language. The 30 quizzes are therefore 9 in French
(`fra`), 9 in English (`eng`), 8 in German (`deu`) and 4 without a language, and two
quizzes that follow each other by date never share a language. The name of a quiz is
written in its language, with a first name from the Faker locale of that language:
`Flore choisie par …`, `Plants picked by …`, `Pflanzen, ausgewählt von …`. A quiz without
a language keeps a `Quiz …` name.

The three official quizzes are French. For a reader who did not ask for French, they are
in the last rank of the feed.

`GET /api/v1/feed` with `Accept-Language: de` lists the 8 German demo quizzes first, then
the 9 English ones, then the French ones and those without a language, each group from
the most recent to the oldest. `GET /api/v1/quizzes/search` keeps them mixed, newest
first.

On a database seeded before the quizzes had a language, every seeded quiz has none.
Apply the migration, then regenerate the quizzes: the ids do not change, so the demo
games stay attached.

```
mvn -N liquibase:update
./seed replay quiz:demo-quizzes
./seed replay quiz:editorial-quizzes
```

### Demo authors

The demo quizzes are authored by a deterministic pool of 8 demo authors
(`DemoIdentities` in `common`, ids `UUID.nameUUIDFromBytes("demo-author:<n>")`),
3 to 4 quizzes each, so the author-name search and the author line of the
mobile cards are demonstrable in dev:

| Id | Type | Order | What it creates |
|---|---|---|---|
| `user:demo-user-profiles` | DEV | 20 | the 8 profile-mirror rows (`user_profile`, `source = 'SEED'`): `instelce`, `élodie`, `jane.doe`, `marc_dupont`, `lea-fleurs`, `botaniste75`, `camille`, `pierre` |

`SEED` rows are never deleted by the Keycloak synchronisation
(`docs/keycloak-profile-sync.md`); `down` deletes exactly those 8 ids and never
a real (`JWT`/`KEYCLOAK`) row. On a database seeded before the demo authors existed, the demo
quizzes still carry random authors; regenerate them, then apply the new seeder:

```
./seed replay quiz:demo-quizzes     # same quiz ids, authors from the demo pool
./seed up --type dev                # applies user:demo-user-profiles
```

Then `GET /api/v1/quizzes/search?name=jane&includeAuthor=true` returns the quizzes
of `jane.doe` with `authorName`.

### Changing the demo volume

`demo-quizzes` ids are deterministic (`quiz:demo-quizzes:1`..`30`). The ten
historical ids (1..10) are unchanged by the enlargement to 30 quizzes, so games
already attached to them remain valid. On an already-seeded dev database, the
ledger skips `up`; use:

```
./seed replay quiz:demo-quizzes     # ids 1..10 stable, 11..30 added
./seed replay quiz:demo-quiz-games  # regenerate games and progression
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

- `docs/ingestion.md` — `./ingest`, the bulk load of the taxon referential and
  of the GBIF occurrences that the seeders and the app read.
- `docs/enrichment.md` — `./enrich` maintenance CLI (media backfill, licence
  repair) and its anti-retry guards. Seeders create data; `./enrich` repairs
  data already in the database.
- `docs/taxon-observations-enrichment.md` — how the enrichment started by quiz creation
  works (outbox, rapid lane, GBIF download batches, tables).

