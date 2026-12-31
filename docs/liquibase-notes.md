# Liquibase in this project (Spring Boot 4.0.3)

Notes from debugging why Testcontainers-backed integration tests kept hitting
`bad SQL grammar` / `relation "taxon" does not exist` even though the schema
looked correctly configured. Read this before touching anything
Liquibase-related, especially in tests.

## Spring Boot no longer runs Liquibase automatically

**Spring Boot 4.x removed Liquibase autoconfiguration from
`spring-boot-autoconfigure` entirely.** There is no `LiquibaseAutoConfiguration`
class anywhere in any `spring-boot-*` jar in this project (verified by
grepping the class listing of every `org.springframework.boot` jar in the
local `.m2` repo — zero hits for "liquibase"). This is a real, confirmed
behavior change from Spring Boot 3.x, not a misconfiguration in this repo.

Practical effect: `spring.liquibase.change-log` in `application.yml` is
**inert for the server**. Setting it does nothing at startup — no bean reads it, no
migration runs, and you get no error or warning either. The app just boots against
whatever schema already happens to exist. Only the `migrate` command below reads it,
as the classpath location of the changelog it applies.

Confirmed by symptom, not just by reading jars: a Spring context with
`liquibase-core` on the classpath, `spring.liquibase.change-log` set, and a
real reachable datasource still produced zero Liquibase log lines and a
missing-table `BadSqlGrammarException` on the first query — even with
`debug: true` and `logging.level.liquibase: DEBUG`, the conditions evaluation
report doesn't mention Liquibase at all (not even in "Negative matches" —
autoconfiguration for it simply isn't a candidate).

## How schema management actually works here

The server never migrates when it starts. The schema is applied by one of two tools,
which run the same master changelog:

- **The `migrate` command of the server jar**, for a deployment and for any machine that
  has the jar or the image but neither Maven nor the sources.
- **The `liquibase-maven-plugin`** (`mvn -N liquibase:update`), a build-time Maven goal
  for development, configured via the root `liquibase.properties` (`url`, `username`,
  `password`, `driver`, `changeLogFile` — the classic Liquibase CLI/plugin property
  format, not a Spring property). See `AGENTS.md` / `docs/modulith.md`.

### The `migrate` command

```bash
./migrate                      # apply the pending change sets
./migrate status               # list the pending change sets, apply nothing
./migrate rollback --count 1   # roll back the last applied change set
./migrate -v                   # same, with the startup logs
```

`./migrate` is a wrapper around `java -jar server.jar migrate`, like `./seed`. The image
of the API runs the same command (`docker run <image> migrate`), and the production stack
runs it before each start of the API (`docs/deployment/architecture.md`).

- **Database**: the datasource of the Spring configuration (`spring.datasource.*`, so
  `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD`
  in the environment, or the defaults of `application.yml`). It does not read
  `liquibase.properties`.
- **Changelog**: `db/changelog/db.changelog-master.yaml` on the classpath of the jar, so
  the migrations always match the code of the jar.
- **Context**: it starts the datasource only, not the modules, because their beans expect
  tables that do not exist before the first migration. It runs under the `cli` profile
  and exports no telemetry.
- **Output**: one `applied`, `pending` or `rolled_back` line per change set, then
  `applied_count`, `pending_count` or `rolled_back_count`.
- **Exit code**: `0` on success, also when nothing was pending. A failing change set
  ends with a status other than zero and a `FAILED` line on the error output that names
  the change set and its file. The change sets before it stay applied; a second run
  starts again at the failing one.

#### `migrate rollback`

`migrate rollback --count <n>` rolls back the last `<n>` applied change sets, the latest
first, each with the rollback its change set declares. It is the `rollbackCount` that the
entries below name, run from the jar or the image instead of Maven.

- `--count` is required and at least 1. A missing or invalid count ends with the status 2
  and the usage. A count above the number of applied change sets ends with the status 1.
  In both cases nothing is rolled back.
- A rollback that fails ends with the status 1 and a `FAILED` line that names the change
  set. The change sets rolled back before it stay rolled back, and each one has its
  `rolled_back` line.
- A rolled back change set is pending again: `migrate status` lists it and `migrate`
  applies it.
- The command reads the changelog of its own jar, so it must run from a version that holds
  the change sets to roll back. A version that predates them cannot roll them back.

**In production, a schema rollback runs through the rollback workflow**
([Deploy and roll back](deployment/deploy-and-rollback.md#roll-back)), which runs this
command from the image that holds the change sets. Do not use
`mvn -N liquibase:rollback` there: the machine has neither Maven nor the sources. Where an
entry below says `rollbackCount <n>` and "before" or "after" the previous API, give that
count and that order to the workflow. `mvn -N liquibase:rollback -Dliquibase.rollbackCount=<n>`
remains the development command, on the database of `liquibase.properties`.

`server/src/main/resources/db/changelog/db.changelog-master.yaml` is the
root changelog; each bounded-context module contributes its own changelog
via `include`, e.g.:

```yaml
databaseChangeLog:
  - include:
      file: db/changelog/taxon/db.changelog-taxon.yaml
```

## Running Liquibase yourself in a test

Since nothing runs it for you, any test that needs real tables (e.g. a
Testcontainers-backed persistence or web integration test) must invoke
Liquibase's Java API directly, before the Spring context that will query the
database is created — typically in a JUnit `@BeforeAll`:

```kotlin
DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
  val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
  Liquibase("db/changelog/db.changelog-master.yaml", ClassLoaderResourceAccessor(), database)
    .update(Contexts())
}
```

The changelog path is resolved via `ClassLoaderResourceAccessor` against the
classpath, exactly like the `include:` paths inside the changelogs
themselves — so a module-local test can point directly at its own
`db/changelog/<module>/db.changelog-<module>.yaml`, while a `server`-level
test that needs everything should point at
`db/changelog/db.changelog-master.yaml` (available transitively once
`server` depends on the module whose changelog is included).

Working reference implementations in this repo:
- `taxon/src/test/kotlin/org/plantaludum/base/taxon/adapter/out/persistence/TaxonPersistenceAdapterArrowContractTest.kt` (module-local changelog)
- `server/src/test/kotlin/org/plantaludum/base/test/BaseWebTest.kt` (master changelog, shared by all web integration tests)
- `server/src/test/kotlin/org/plantaludum/base/test/TestPostgres.kt` (container + datasource wiring + master changelog, used by full-context boot tests)

For the Testcontainers side of this setup, see `docs/testcontainers.md`.

## Testcontainers + `@DynamicPropertySource` timing gotcha

With a small `@SpringBootTest(classes = [SomeModuleConfig::class])`, the
usual pattern works fine:

```kotlin
@Testcontainers
class SomeTest {
  companion object {
    @Container @JvmStatic val postgres = PostgreSQLContainer("postgres:17-alpine")
    @DynamicPropertySource @JvmStatic fun props(registry: DynamicPropertyRegistry) { ... }
  }
}
```

But with a **large `@Import` graph** (e.g. `PlantaludumApplication` →
`ServerConfig` → `UserModuleConfig` + `TaxonModuleConfig` + `CommonConfig`),
this can fail with:

```
java.lang.IllegalStateException: Mapped port can only be obtained after the container is started
```

Root cause: `DataSourceAutoConfiguration$EmbeddedDatabaseCondition` gets
evaluated (as part of processing one of the imported module configs) before
the `@Testcontainers` JUnit extension's `beforeAll` callback — which starts
`@Container`-annotated fields — has actually run. It's a race that a small
config graph doesn't lose but a large one can, since bean-definition
processing starts sooner relative to extension callback ordering.

**Fix**: don't rely on `@Testcontainers`/`@Container` lifecycle management at
all for this case. Start the container eagerly at companion-object
initialization instead:

```kotlin
companion object {
  @JvmStatic
  val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
  // no @Testcontainers, no @Container — just DynamicPropertySource below
}
```

This guarantees the container is running before the class can even be
referenced, regardless of extension ordering. No `@AfterAll` shutdown is
needed — Testcontainers' Ryuk sidecar cleans containers up on JVM exit.

## Stale H2 test config (removed, but watch for it coming back)

`server/src/test/resources/application.yml` used to override
`spring.datasource.*` to point at an in-memory H2 database
(`jdbc:h2:mem:hexdemo`), left over from an older reference template. **H2 is
not even a project dependency** (`org.h2.Driver` isn't on the classpath), so
the moment any test provides its own real datasource properties (e.g. via
`@DynamicPropertySource` pointing at a Testcontainers Postgres), Spring still
picks up the *other* leftover `driverClassName: org.h2.Driver` from this file
(dynamic properties only override the keys you explicitly set) and blows up
with `Cannot load driver class: org.h2.Driver`. This block has been removed.
If it resurfaces (e.g. via a careless merge from the old template), delete it
again rather than trying to make H2 work — the project is Postgres-only.

## Quiz title search: `unaccent` + native full text

The search slice adds three changesets, all additive and applied only by
`mvn -N liquibase:update` — never at boot (see above):

| ChangeSet | Content |
|---|---|
| `quiz-3-unaccent-extension` | `CREATE EXTENSION IF NOT EXISTS unaccent` |
| `quiz-4-quiz-name-unaccent-function` | the `plantaludum_unaccent(text)` wrapper (below) |
| `quiz-5-quiz-name-search-fts` | generated column `quiz.name_search` + GIN index `idx_quiz_name_search` |

Rollback runs in reverse changeset order: the index and the column, then the
function, then the extension. No `CASCADE` is ever used, and nothing depends on
the extension by the time it is dropped.

**`pg_trgm` is gone.** On 2026-12-02 the user replaced substring matching with
native PostgreSQL full text search: word-based (every word required, AND),
per-word prefix matching, config `simple` (no language: no stemming, no stop
words, so short words like "de" are indexed), relevance ordering. Fuzzy
matching was explicitly rejected, so the trigram extension and index left the
changelog; that branch history existed between 2026-12-01 and 2026-12-02 and is
superseded. `unaccent` stays: "pres" must still find "prés".

The vector is a **stored generated column**:

```sql
ALTER TABLE quiz ADD COLUMN name_search tsvector
  GENERATED ALWAYS AS (to_tsvector('simple', plantaludum_unaccent(name))) STORED;
CREATE INDEX idx_quiz_name_search ON quiz USING gin (name_search);
```

Two consequences worth knowing before changing this:

- **The `ALTER TABLE … ADD COLUMN … GENERATED … STORED` rewrites the table
  once.** Fine at the current catalogue size; on a large table it is a planned
  maintenance window, not a hot migration.
- **The generated column can only use IMMUTABLE functions.** `unaccent()` is
  STABLE, hence the wrapper below.

### The `plantaludum_unaccent` wrapper

```sql
CREATE OR REPLACE FUNCTION plantaludum_unaccent(value text)
RETURNS text
LANGUAGE sql
IMMUTABLE STRICT PARALLEL SAFE
SET search_path = pg_catalog, public
AS $$
  SELECT public.unaccent('public.unaccent'::regdictionary, value)
$$;
```

Both the function and the dictionary are schema-qualified and the search path
is pinned on the function, so the call cannot resolve to a different object
depending on the caller's `search_path`.

**The dictionary is frozen from here on.** Declaring the wrapper `IMMUTABLE`
tells PostgreSQL the result only depends on the input; that is true only while
`public.unaccent` (the text search dictionary) stays unchanged. Editing that
dictionary — adding or changing mappings — invalidates the stored vectors
without PostgreSQL noticing. Any dictionary change must be paired, in the same
migration, with dropping and re-adding the generated column (or a full
`UPDATE` of `name` so the vectors are recomputed) and a `REINDEX` of
`idx_quiz_name_search`.

### The query

The term never reaches `to_tsquery` as text. It is tokenized in SQL, and only
plain alphanumeric tokens are joined into the query string:

```sql
SELECT COALESCE(string_agg(m[1] || ':*', ' & '), '')
FROM regexp_matches(lower(plantaludum_unaccent(:term)), '[[:alnum:]]+', 'g') AS m
```

"pres fleur" becomes `pres:* & fleur:*`, so both words must be present as
prefixes, anywhere in the title. Punctuation and `%`/`_` are simply dropped by
the tokenizer; they are inert, not literal (the old `escapeLike` existed only
for the `LIKE` predicate and is gone). A term with no usable word (blank,
`%_!`) yields an empty result on purpose, documented in the spec.

The predicate and ordering are:

```sql
WHERE name_search @@ to_tsquery('simple', :tsQuery)
ORDER BY ts_rank(name_search, to_tsquery('simple', :tsQuery)) DESC,
         created_at DESC, id ASC
```

The native branch mirrors the Criteria visibility guard and the other filters;
the page entities are then reloaded through the aggregate machinery with the
guard re-applied (defence in depth) and reordered in memory.

`EXPLAIN` on a 200k-row measurement set: the GIN index serves the predicate
(`Bitmap Index Scan on idx_quiz_name_search`), for selective and broad terms
alike, in custom and forced-generic plans.

### If `CREATE EXTENSION` is refused on the target environment

`unaccent` is a trusted extension since PostgreSQL 13, so the database owner
can usually install it; some managed platforms still restrict extensions. The
full text machinery itself is PostgreSQL core and needs no extension. If
`unaccent` cannot be installed:

- the changeset fails and stays unapplied, and the function/column changesets
  after it do not run either — **the search endpoint then fails**, because the
  generated column calls `plantaludum_unaccent`. A refused extension is a
  deployment decision, not something to skip quietly;
- to keep search working **without accent folding**, create the wrapper as an
  identity function instead:

  ```sql
  CREATE OR REPLACE FUNCTION plantaludum_unaccent(value text)
  RETURNS text LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
  AS $$ SELECT value $$;
  ```

  The generated column and index are then created normally: word search stays
  functional and case-insensitive, only accents are no longer ignored on that
  environment. No deployment is blocked on the extension.

Do not replace the extension with a divergent application-level definition of
“unaccented”; one definition, in SQL, keeps the column and the term in sync.

## Editorial quiz type: `quiz-6-editorial-quiz-type`

A **data-only** changeset: no DDL. The official Plantaludum quizzes already exist
as `USER_REGISTERED` / `GLOBAL` rows authored by the synthetic editorial author;
the backfill tags them.

```sql
UPDATE quiz SET type = 'EDITORIAL'
WHERE type = 'USER_REGISTERED'
  AND author = '438bc830-df5e-3c75-baad-be64b1f08d1e'
  AND visibility = 'GLOBAL';
```

- The UUID literal is `UUID.nameUUIDFromBytes("plantaludum:editorial-author")`.
  It is shared by the backfill, `EditorialQuizzesSeeder` and the anti-drift test
  (`EditorialAuthorDriftTest`); change all three together or the guard fails.
- `EDITORIAL` is 9 characters: it fits `quiz.type VARCHAR(20)`, which has no
  `CHECK` constraint.
- Idempotent: the predicate only matches `USER_REGISTERED` rows, so replaying
  it updates nothing. On an empty database it updates 0 rows and the editorial
  seeder then writes `EDITORIAL` directly.
- Rollback (`rollbackCount 1` on the module-local changelog, or the equivalent
  on the master changelog):

  ```sql
  UPDATE quiz SET type = 'USER_REGISTERED' WHERE type = 'EDITORIAL';
  ```

  Correct by construction as long as only the seeder creates `EDITORIAL` rows:
  the API never does. After a rollback, redeploy the previous API **after**
  the rollback, not before.

### Deployment order and the transient window

The currently deployed API (`main@eda69bd`) does **not** know `EDITORIAL`:
`QuizType.valueOf("EDITORIAL")` throws and every read of such a row (search,
feed, get by id, game recording) fails with a 500. The order is therefore
imposed:

1. deploy the new API (it reads both the old and the new rows),
2. then `mvn -N liquibase:update`.

Between the two steps (new API online, migration not yet applied), the database
has no `EDITORIAL` row: `GET /api/v1/quizzes/search?type=EDITORIAL` returns an
**empty page**, not an error. That is a silent, transient state — nothing to
monitor except the expected empty result.

Rollback is the reverse: `rollbackCount 1` first, then redeploy the previous
API. Never run a migration at application boot (see the top of this document).

### Aggregate sorts: measured `EXPLAIN`

`EXPLAIN (ANALYZE, BUFFERS)` on the enriched dev database: 33 quizzes
(30 demo + 3 editorial), 224 `quiz_species` rows, 138 `quiz_game` rows
(120 `COMPLETED` + 18 `ABANDONED`).

`POPULARITY` (page of 20):

```
Limit (actual time=0.744..0.748 rows=20)
  -> Sort Key: COALESCE(count(*),0) DESC, q.created_at DESC, q.id
       Sort Method: quicksort  Memory: 29kB
       -> Nested Loop Left Join (rows=33)
            Join Filter: quiz_game.quiz_id = q.id  (375 removed)
            -> Seq Scan on quiz q (33 rows, visibility = 'GLOBAL')
            -> GroupAggregate (quiz_game, 120 COMPLETED rows, 18 filtered)
Buffers: shared hit=15   Execution Time: 0.857 ms
```

`PLANT_COUNT` (page of 20):

```
Limit (actual time=0.382..0.386 rows=20)
  -> Sort Key: COALESCE(count(DISTINCT quiz_species.taxon_id),0) DESC,
               q.created_at DESC, q.id
       Sort Method: quicksort  Memory: 29kB
       -> Merge Left Join (rows=33)
            -> Sort (q.id) -> Seq Scan on quiz q (33 rows)
            -> GroupAggregate (quiz_species, 224 rows)
Buffers: shared hit=6   Execution Time: 0.456 ms
```

**Decision: no index added.** At this volume both plans are sequential
scans with an in-memory quicksort, under 1 ms, and the sort is a page-level
`LIMIT 20` after the join. The candidate indexes — `quiz_game (quiz_id) WHERE
status = 'COMPLETED'` and `quiz_species (quiz_id)` — should be measured again
when the catalogue or game history grows (the current row estimates are 1, so
the planner cannot yet choose an index path that would matter). Adding an index
without that measurement is explicitly out of scope for v1.

## Profile mirror: `user-profile-1..4`

Changelog `user/src/main/resources/db/changelog/user/db.changelog-user-profile.yaml`,
included by `db.changelog-user.yaml`. **No changeset touches `quiz`.**

| changeSet | Content | Rollback |
|---|---|---|
| `user-profile-1-unaccent` | `CREATE EXTENSION IF NOT EXISTS unaccent` + `CREATE OR REPLACE FUNCTION plantaludum_unaccent(text)`, body identical to `quiz-4` (pinned by `server/.../UnaccentFunctionDriftTest`) | documented no-op (`SELECT 1`): the function and extension are owned by `quiz-3/4` |
| `user-profile-2-user-profile` | `user_profile (id PK, username, source JWT\|KEYCLOAK\|SEED, source_as_of, created_at, updated_at)` + generated STORED `username_search = to_tsvector('simple', regexp_replace(plantaludum_unaccent(username), '[^[:alnum:]]+', ' ', 'g'))` | `DROP TABLE IF EXISTS user_profile` |
| `user-profile-3-user-profile-fts-index` | GIN `idx_user_profile_username_search` | `DROP INDEX IF EXISTS …` |
| `user-profile-4-sync-state` | single-row `user_profile_sync_state (id = 1, events_cursor, last_full_scan_at)` | `DROP TABLE IF EXISTS user_profile_sync_state` |

### Why the user changelog redefines `plantaludum_unaccent`

The `user` module's tests run its changelog alone (the `quiz` changelog is not on their path), and
the generated `username_search` column needs the immutable wrapper. On a full database the master
runs `quiz-4` first, so `user-profile-1` is a no-op. The wanted side effect: `quiz-4`'s rollback
(`DROP FUNCTION` without CASCADE) **fails while `user_profile.username_search` exists** — roll back
`user-profile-*` first.

### Separators in usernames

`to_tsvector('simple', 'jane.doe')` keeps one host-like lexeme `jane.doe`, so `jane:*` would not
match. The vector replaces every non-alphanumeric run with a space first, which aligns it on the
query tokenization (`common.persistence.FullTextSearch`, `[[:alnum:]]+`). Quiz titles are unchanged.

### Deployment order and the transient window

1. Deploy the new API. 2. `mvn -N liquibase:update` (4 changesets). 3. Provision Keycloak events
and the `plantaludum-sync` client (`docs/keycloak-profile-sync.md`). 4. The startup reconciliation
fills the mirror.

New API before the migration: the JWT path and the scheduler are best-effort (WARN, no request
lost), but `name=…` searches fail (missing table) — deploy and migrate **in the same window**. An old
API on a migrated database ignores the new tables. Rollback: `rollbackCount 4` on the user changelog
only, then the previous API.

Verified on the dev database (2026-12-07): `mvn -N liquibase:update` → `Run: 4, Previously run: 17`.
Rollback/idempotence: `UserProfileMigrationTest` (dedicated container, `rollback(4)` on the
module-local changelog, exact return to `user_friendship` + `user_block`, update again).

### Measured `EXPLAIN` (dev database: 33 quizzes, 8 SEED + 2 Keycloak profiles)

With `SET enable_seqscan = off` (at this volume the default planner picks sequential scans, as
expected; the plans below prove the indexes are usable):

- **Author resolution** (`name=jane`): `Bitmap Index Scan on idx_user_profile_username_search`
  → `Bitmap Heap Scan on user_profile` → sort `(username, id)`; 0.128 ms, shared hit=7.
- **Full-text OR author predicate alone**: `BitmapOr` of `Bitmap Index Scan on idx_quiz_name_search`
  (`name_search @@ 'fleur':*`, 2 rows) and `Bitmap Index Scan on idx_quiz_author`
  (`author = '<jane.doe id>'`, 4 rows) → `Bitmap Heap Scan on quiz`; 0.694 ms.
- **Full page query as bound by the adapter** (anonymous, `(fts OR author IN (…)) AND visibility =
  'GLOBAL'`, relevance order): the planner prefers `Bitmap Index Scan on idx_quiz_visibility`
  (43 rows) then filters the OR (6 rows kept) and sorts; 0.274 ms. Choosing the visibility index
  over the `BitmapOr` is a cost decision at this volume, not a missing index.

No new index on `quiz`.

## Occurrence detail: `observation-3` / `observation-4`

Two changeSets in `db.changelog-observation.yaml`, separate so that the additive
part and the destructive part can be rolled back or redeployed on their own.

| ChangeSet | Change | Rollback |
|---|---|---|
| `observation-3-occurrence-detail` | `observation`: add `event_time TIME`, `institution_code TEXT`, `source_url TEXT` (all nullable); indexes `idx_observation_taxon_id (observation.taxon_id)` and `idx_observation_media_observation_id (observation_media.observation_id)` | drop the two indexes, then the three columns |
| `observation-4-drop-observation-country` | `observation`: drop `country` | add `country TEXT` back, nullable and **empty** |

`ObservationMigrationTest` applies the module changelog, rolls back 2 changeSets,
checks the schema, and applies it again (container of its own).

### Deployment order

The previous application code writes `country` on every ingestion, so it fails
once `observation-4` has run. Deploy the matching code **with** the migration
(single instance: stop the old API, `mvn -N liquibase:update`, start the new
one). Rollback: `rollbackCount 1` for `observation-4` (or 2 for both), **then**
redeploy the previous code. The old `country` values are not restored; the
previous code fills the column again only for the observations it saves
afterwards.

### Measured `EXPLAIN` (copy of the dev database, 400 observations)

`SELECT * FROM observation WHERE taxon_id IN (…3 taxa…)`: the planner keeps a
sequential scan at this size (0.05 ms, 20 buffers); with sequential scans
disabled it uses `idx_observation_taxon_id` (bitmap index scan, 6 buffers). The
index is there for the detail read path as the cache grows.

## Catalogue of Life referential: `taxon-4..7`, `observation-5/6`, `quiz-7/8`

Taxon ids become Catalogue of Life ids (`VARCHAR(32)`, e.g. `3W7ZK`). The stored
GBIF backbone keys cannot be converted, so these changeSets are **destructive on
every environment**; this is acceptable only because the application is not
deployed.

| ChangeSet | Change |
|---|---|
| `taxon-4-col-referential` | taxon tables rebuilt empty with `VARCHAR` ids and the ColDP columns |
| `taxon-5-multilingual-names` | names in every language, several per language, one preferred |
| `taxon-6-unaccent` | no-op marker: `plantaludum_unaccent` stays owned by `quiz-3`/`quiz-4` |
| `taxon-7-search` | precomputed folded names and their trigram indexes |
| `observation-5-col-taxon-id` | cache and refresh state emptied, `VARCHAR` ids, `species_taxon_id` |
| `observation-6-slim` | columns no read uses dropped |
| `quiz-7-col-taxon-id` | quizzes, species, pins, games, errors, progression and likes emptied, `VARCHAR` ids (label `ref01-purge`) |
| `quiz-8-reset-quiz-seeders` | the three quiz seeders removed from `seeder_history` (label `ref01-purge`) |

### Deployment order

The previous code cannot read the new schema: stop the API,
`mvn -N liquibase:update`, start the new one, then follow the operator order of
`docs/seeders.md` (`./ingest coldp`, `./seed up`, `./seed up --type prod`,
`./ingest gbif from-zip`). The purge needs no manual command. Accounts,
profiles and friendships are kept.

### Foreign key around the type change (B-1)

`taxon-4` drops `taxon_vernacular_name`'s foreign key to `taxon` before changing
both `taxon_id` columns to `VARCHAR`, then adds it back: PostgreSQL refuses to
change the type of a column on either side of a foreign key whose other side
still has the old type, whatever the order.

### Rollback

Every rollback restores the previous structure **empty**. Roll back `taxon-7`
before `quiz-4`: `quiz-4`'s rollback drops `plantaludum_unaccent` without
`CASCADE` and fails while the `taxon-7` columns depend on it.

`QuizEditorialMigrationTest` applies the quiz changelog with `!ref01-purge` to
test the earlier changeSets on data the purge would erase.

## Dataset dictionary: `observation-7` / `observation-8`

Every observation carried the same 36-character dataset key as `text` (37 bytes per
row, about 96 MB of the 587 MB heap on the dev database: 2,590,019 observations, one
dataset). `observation-7-gbif-dataset-dictionary` moves it to a dictionary:

- `gbif_observation_dataset (id SMALLINT identity PK, dataset_key VARCHAR(36) UNIQUE)`;
- `observation.dataset_id SMALLINT` with a foreign key to it, filled from the old
  column, which is then dropped. **No purge**: every observation is kept.

The backfill rewrites every row and `DROP COLUMN` frees nothing, so
`observation-8-reclaim-observation-space` runs `VACUUM (FULL, ANALYZE) observation`
outside a transaction (`runInTransaction: false`). It locks the table while it runs.

Measured on a disposable database with the dev volume and column widths
(2,590,019 rows): heap 547 → 450 MB, total 814 → 717 MB; the `UPDATE` takes
83 s and the `VACUUM FULL` 12 s. Without `observation-8` the table reaches 1,628 MB.
A native `UUID` column (16 bytes, no join) would have saved about 54 MB instead of 97.

Apply with `mvn -N liquibase:update`, API stopped (the previous code writes
`dataset_key`). Rollback: `dataset_key` comes back as text, filled from the
dictionary.

## Games without a score: `quiz-10-games-without-score`

The changeSet empties `quiz_game`, `quiz_game_error` and `quiz_progression`,
then replaces the score columns by the number of questions, the right answers,
the settings and the reason of each mistake. Times become `TIMESTAMPTZ`.
Emptying is acceptable only because the application is not deployed and the app
has never sent a game; the stored rows could not be converted.

- `quiz_game.id` is supplied by the client and is the idempotency key of
  `POST /api/v1/quiz-games`.
- `idx_quiz_game_history` serves the history: the games of one user, the latest
  end time first, then by id.

### Deployment order

Apply the changeSet together with the API that ships SDK 0.10.0: the previous
API can neither read nor write these tables afterwards. In development, run
`./seed replay quiz:demo-quiz-games` after the migration.

### Rollback

`rollbackCount 1` restores the previous columns on empty tables: the games
recorded since the migration are lost. `QuizGamesWithoutScoreMigrationTest`
covers the update and the rollback. The changeSet carries the label
`games-without-score`, which `QuizEditorialMigrationTest` excludes so that its
own rollback counts still target `quiz-6..8`.

## Visibility map of `observation`: `observation-11`

`observation-11-set-observation-visibility-map` runs `VACUUM (ANALYZE) observation`, outside a
transaction as `observation-8` does. `VACUUM FULL` (`observation-8`) and the type change of
`observation-10` rewrite the table and leave its visibility map empty, and autovacuum had not run
since. Without the map an index-only scan reads the table for every row: the draw of the photos of
a game (`POST /api/v1/quizzes/{id}/game-photos`) then read 7,000 to 15,000 table pages per
species, about 3 s for a first game.

The changeSet has the label `game-photos`, which `ObservationMigrationTest` leaves out with
`taxon-observations-enrichment`: its rollbacks count changeSets from the end of the changelog.
After a migration that rewrites `observation`, run the `VACUUM` again.

## Usage statistics consent: `usage-statistics-consent-1`

Changelog `user/src/main/resources/db/changelog/user/db.changelog-usage-statistics-consent.yaml`,
included last by `db.changelog-user.yaml`. One additive changeSet:
`usage_statistics_consent (user_id VARCHAR(255) PK, accepted BOOLEAN, answered_at TIMESTAMPTZ)`,
every column `NOT NULL`. An account without a row has not answered. The table has no foreign key
to `user_profile`: an answer can be recorded before the profile of the account is.

- **Compatibility with the deployed version**: a version of the API that does not know the table
  ignores it. A version that knows it answers `500` on
  `GET` and `PUT /api/v1/usage-statistics-consent` until the table exists, and its profile
  catch-up fails (WARN, retried at the next poll) each time it meets a deleted account. Run
  `mvn -N liquibase:update` first, then deploy.
- **Rollback**: `DROP TABLE IF EXISTS usage_statistics_consent`. The stored answers are lost and
  every account reads as not answered again. Roll back **after** the previous API is redeployed.
- The changeSet has the label `usage-statistics-consent`. `UserProfileMigrationTest` leaves it out
  because its `rollback(4)` counts changeSets from the end of the user changelog. On a real
  database, a rollback of `user-profile-1..4` now takes `rollbackCount 5`.

Verified on the dev database (2026-12-23): `mvn -N liquibase:update` → `Run: 1, Previously run: 41`;
`mvn -N liquibase:rollback -Dliquibase.rollbackCount=1` drops the table; a second update creates
it again. `UsageStatisticsConsentMigrationTest` covers the update, the rollback and the update
again on a container of its own.

## Feedback: `feedback-1`

Changelog `feedback/src/main/resources/db/changelog/feedback/db.changelog-feedback.yaml`, included
by the master changelog after the user changelog. The `feedback` module is in the `searchPath` of
the Liquibase plugin in the root `pom.xml`. One additive changeSet creates the table `feedback`,
which is both the record of the feedbacks and the queue of their forwarding to the issue tracker:

| Column | Type | Note |
|---|---|---|
| `id` | `varchar(255)` PK | generated by the API |
| `type` | `varchar(32)` not null | `improvement`, `idea`, `bug` or `other` |
| `status` | `varchar(16)` not null | `pending`, `forwarded` or `rejected` (check) |
| `message` | `text` | null once forwarded |
| `contact_email` | `varchar(320)` | null without consent, null once forwarded |
| `app_version`, `platform`, `os_version`, `device_model`, `language`, `environment` | `varchar(100)` | null once forwarded |
| `created_at` | `timestamptz` not null | |
| `forwarded_at` | `timestamptz` | |
| `tracker_issue_id` | `varchar(64)` | identifier of the issue, such as `PLANT-120` |
| `attempts` | `integer` not null, default 0 | failed forwardings |
| `next_attempt_at` | `timestamptz` not null | |
| `lease_token` `uuid`, `lease_until` `timestamptz` | | both null or both set (check `feedback_lease_whole`) |

- The check `feedback_forwarded_is_erased` refuses a `forwarded` row that still holds a message, a
  device information or an email. The partial index `feedback_due` on `(next_attempt_at, id)`
  covers `pending` rows only and serves the claim of the next feedback to forward.
- **Compatibility with the deployed version**: a version of the API that does not know the table
  ignores it. A version that knows it answers `500` on `POST /api/v1/feedback` until the table
  exists, and its forwarding job fails at each pass (WARN, retried 5 seconds later).
- **Deployment order**: run `mvn -N liquibase:update` first, then deploy.
- **Rollback**: `DROP TABLE IF EXISTS feedback`. The rollback drops the feedbacks not forwarded
  yet: they are lost, since they exist nowhere else. The issues already created stay in the issue
  tracker; only the trace of their forwarding is lost. Roll back **after** the previous API is
  redeployed, and only once no `pending` row is left, or after exporting those rows.
- The changeSet is the last one of the module changelog, so a rollback of the module counts from
  it. On a real database, check with `rollbackCount` which changeSet ran last: the master
  changelog includes the seeder changelog after this one.

Verified on the dev database (2026-12-24): `mvn -N liquibase:update` → `Run: 1, Previously run: 43`.
The rollback was not run on the dev database. `FeedbackMigrationTest` covers the update, the
checks, the rollback and the update again on a container of its own.

## Quiz language: `quiz-11-quiz-language`

One additive changeSet in `db.changelog-quiz.yaml`: `quiz.language VARCHAR(3)`, nullable, the
ISO 639-3 code of the language of the quiz name. There is no backfill and no index: the existing
rows keep `NULL`, which means that the language is not known, and the feed sorts the visible
quizzes on a computed rank that no index serves.

- **Compatibility with the deployed version**: a version of the API that does not know the column
  neither reads nor writes it, and its inserts leave it `NULL`. A version that knows it fails on
  every read and write of a quiz until the column exists. Run `mvn -N liquibase:update` first,
  then deploy.
- **Rollback**: `rollbackCount 1` drops the column, and the stored languages are lost. Roll back
  **after** the previous API is redeployed.
- The changeSet has the label `quiz-language`. `QuizEditorialMigrationTest` leaves it out because
  its rollbacks count changeSets from the end of the quiz changelog.

Verified on the dev database (2026-12-25): `mvn -N liquibase:update` → `Run: 1, Previously run: 45`;
`mvn -N liquibase:rollback -Dliquibase.rollbackCount=1` drops the column; a second update adds it
again. `QuizLanguageMigrationTest` covers the update, the rollback and the update again on a
container of its own.

## Dataset information: `observation-13-dataset-information`

One additive changeSet on the dataset dictionary `gbif_observation_dataset`, which held `id` and
`dataset_key` only:

| Column | Type | Note |
|---|---|---|
| `title`, `doi`, `publisher_name`, `citation` | `text` | null until GBIF gives them |
| `license` | `text` | the text GBIF gives, usually a Creative Commons address |
| `metadata_read_at` | `timestamptz` | last complete reading; null before the first one |
| `metadata_next_read_at` | `timestamptz` | null for a dataset never read, which makes it due |
| `has_displayable_photo` | `boolean` not null, default `false` | recomputed by the `gbif-dataset-metadata` job |

No index is added: the table holds one row per dataset, a few hundred at most.

- **Compatibility with the deployed version**: a version of the API that does not know the columns
  keeps inserting `dataset_key` alone, and the new columns take null or their default. A version
  that knows them fails its `gbif-dataset-metadata` pass (WARN, retried at the next pass) and
  answers `500` on `GET /api/v1/observations/photo-sources` until the columns exist.
- **Deployment order**: run `mvn -N liquibase:update` first, then deploy.
- **Rollback**: drops the eight columns. The dictionary and `observation.dataset_id` are untouched.
  The dataset information is lost and is read from GBIF again after the next update. Roll back
  **after** the previous API is redeployed.
- The changeSet has the label `dataset-information`, which `ObservationMigrationTest` leaves out
  because its rollbacks count changeSets from the end of the changelog.

Verified on the dev database (2026-12-25): `mvn -N liquibase:update` → `Run: 1, Previously run: 45`;
`mvn -N liquibase:rollback -Dliquibase.rollbackCount=1` drops the columns; a second update adds
them again. `DatasetInformationMigrationTest` covers the update, the rollback and the update again
on a container of its own.

## Quiz edition: `quiz-12-species-changed-at` and `quiz-13-enrichment-outbox-per-request`

Two changeSets in `db.changelog-quiz.yaml`, for the edit of a quiz.

`quiz-12` adds `quiz.species_changed_at TIMESTAMPTZ`, nullable: when the set of species of the quiz
last changed. There is no backfill: `NULL` means that it never changed.

- **Compatibility with the deployed version**: a version of the API that does not know the column
  neither reads nor writes it, and its inserts leave it `NULL`. A version that knows it fails on
  every read of a quiz until the column exists.
- **Rollback**: drops the column. A game started before an edit is then checked against the species
  the quiz has when the game is sent, and can be refused.
- The changeSet has the label `quiz-species-changed-at`. `QuizEditorialMigrationTest` leaves it out
  because its rollbacks count changeSets from the end of the quiz changelog.

`quiz-13` lets `quiz_taxons_observations_enrichment_outbox` hold several requests per quiz:

| Column | Type | Note |
|---|---|---|
| `id` | `bigint` identity | the new primary key, instead of `quiz_id` |
| `trigger_type` | `varchar(32)` not null, default `QUIZ_CREATED` | `QUIZ_CREATED` or `QUIZ_EDITED` |
| `source_id` | `varchar(255)` | null for a creation, whose source is the quiz id |

The index `quiz_taxons_observations_enrichment_outbox_quiz` on `quiz_id` replaces the former key
for the deletion of a quiz.

- **Compatibility with the deployed version**: an insert of `(quiz_id, taxon_ids)` alone still
  works through the defaults. A version of the API that leases by `quiz_id` takes all the rows of a
  quiz at once and sends them under the quiz id, which is right only while each quiz has one row.
  The changeSet is therefore **applied together with the new API**, the only one to write edit rows.
- **Rollback**: deletes the edit rows, whose species are then not evaluated, and restores the
  primary key on `quiz_id`. Roll back **after** the previous API is redeployed, so that no edit row
  is written meanwhile.
- The changeSet has the labels `taxon-observations-enrichment` and `quiz-edit-enrichment`: the tests
  that leave the first one out have no outbox table to change.

**Deployment order**: run `mvn -N liquibase:update`, then deploy the API at once.

Verified on the dev database (2026-12-26): `mvn -N liquibase:update` → `Run: 2, Previously run: 47`;
`mvn -N liquibase:rollback -Dliquibase.rollbackCount=2` reverts both; a second update applies them
again. `QuizSpeciesChangedAtMigrationTest` and `QuizTaxonsObservationsEnrichmentMigrationTest` cover
the update, the rollback and the update again on containers of their own.

## Species descriptions: `species-description-1`

Changelog `species-description/src/main/resources/db/changelog/species-description/db.changelog-species-description.yaml`,
included by the master changelog after the feedback changelog. The `species-description` module is
in the `searchPath` of the Liquibase plugin in the root `pom.xml`. One additive changeSet creates
seven tables:

| Table | Holds | Keys |
|---|---|---|
| `description_schema` | one row per loaded version of the schema: repository, reference, commit, date of the commit, `loaded_at`, `current` | `source_commit` unique; partial unique index `description_schema_single_current` on `current` where it is true |
| `description_node` | the nodes of a version: `path`, `parent_path`, `position`, `key`, `type` (`GROUP`, `LIST`, `FIELD`), `opened_by`, and for a field `kind`, `unit`, `min_value`, `max_value`, `max_length`, `markdown`, `identifies_item` | primary key `(schema_id, path)`; check `description_node_field_has_kind` (a field has a kind, another node has none); deleted with its version |
| `description_option` | the options of the choice fields of a version: `key`, `position`, `default_weight` | primary key `(schema_id, field_path, key)`; deleted with its field |
| `description_label` | one text per position, kind (`LABEL`, `HELP`, `PLACEHOLDER`) and language (ISO 639-3), with its `origin` (`BOTASCOPIA` or `PLANTALUDUM`) | primary key `(path, option_key, kind, language)`; `option_key` is empty for a node |
| `taxon_description_value` | one value of one taxon: `path` (data path, with `type0`), `field_path` (schema path, with `[]`), `value` (`jsonb`), `verified`, `origin`, `updated_at` | unique `(taxon_id, path)`; index on `field_path` |
| `description_source` | each distinct source once: `kind`, `reference` | unique index `description_source_unique` on `(kind, md5(reference))` |
| `taxon_description_value_source` | the sources of a value, in order | primary key `(value_id, position)`; deleted with its value |

- `description_label` has no schema version: a text belongs to a position, so a text added outside
  a schema load outlives the next version. The path of the items of a list is the path of the list
  followed by `[]`.
- The trigger `description_label_touch` sets `updated_at` to the clock at every insert and update
  of a text, whatever the statement gives. The API tells that the texts changed from their count
  and their latest `updated_at`, so a text changed by hand is served at the next read and changes
  the `ETag` of the schema.
- `taxon_description_value.taxon_id` has no foreign key to `taxon`: the module reads the
  referential through `taxon-api` only.
- The unique index of `description_source` is on a hash because a reference is free text of any
  length, and a B-tree entry cannot hold more than a third of a page.
- **Compatibility with the deployed version**: a version of the API that does not know the tables
  ignores them. A version that knows them answers `500` on `GET /api/v1/taxons/{id}/description`
  and `GET /api/v1/description-schema` until the tables exist; nothing else reads them.
- **Deployment order**: the migration can run before or after the deployment. Run it first, so
  that the two reads never fail.
- **Rollback**: drops the seven tables and the function of the trigger. The loaded schemas, the
  texts and every description are lost. `./ingest botascopia schema` and `./ingest botascopia data`
  restore what came from Botascopia (`docs/ingestion.md`); a text added in Plantaludum is not
  restored. Roll back **after** the previous API is redeployed.
- The changeSet is the only one of the module changelog. On a real database, check with
  `rollbackCount` which changeSet ran last: the master changelog includes the seeder changelog
  after this one.

`SpeciesDescriptionMigrationTest` covers the update, the keys and checks above, the trigger, the
rollback and the update again on a container of its own.
