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
**inert**. Setting it does nothing — no bean reads it, no migration runs, and
you get no error or warning either. The app just boots against whatever
schema already happens to exist.

Confirmed by symptom, not just by reading jars: a Spring context with
`liquibase-core` on the classpath, `spring.liquibase.change-log` set, and a
real reachable datasource still produced zero Liquibase log lines and a
missing-table `BadSqlGrammarException` on the first query — even with
`debug: true` and `logging.level.liquibase: DEBUG`, the conditions evaluation
report doesn't mention Liquibase at all (not even in "Negative matches" —
autoconfiguration for it simply isn't a candidate).

## How schema management actually works here

Production/dev schema is applied by the **`liquibase-maven-plugin`** (a
build-time Maven goal), configured via the root `liquibase.properties`
(`url`, `username`, `password`, `driver`, `changeLogFile` — the classic
Liquibase CLI/plugin property format, not a Spring property). This runs
*outside* the application process entirely. See `AGENTS.md` / `docs/modulith.md`
for the `mvn liquibase:update`-style workflow.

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

## Search extensions and the trigram index on `quiz.name` (EXP-02A)

The search slice adds three changesets, all additive and applied only by
`mvn -N liquibase:update` — never at boot (see above):

| ChangeSet | Content |
|---|---|
| `quiz-3-search-extensions` | `CREATE EXTENSION IF NOT EXISTS pg_trgm` and `CREATE EXTENSION IF NOT EXISTS unaccent` |
| `quiz-4-quiz-name-unaccent-function` | the `plantaludum_unaccent(text)` wrapper (below) |
| `quiz-5-quiz-name-trgm-index` | `idx_quiz_name_trgm ON quiz USING gin (plantaludum_unaccent(upper(name)) gin_trgm_ops)` |

Rollback runs index, then function, then extensions (reverse changeset order),
and never uses `CASCADE`: nothing depends on an extension by the time it is
dropped, and if a future object starts depending on one, the rollback must be
revisited instead of dropping it out from under that object.

The index expression is `plantaludum_unaccent(upper(name))`, exactly the left
side of the filter. This matters: tracing the prepared statement Spring Data
emitted before the post-review change showed `UPPER("quiz"."name") LIKE
UPPER(?)` — not `LOWER` — so an index on `lower(name)` would never have been a
candidate. With the raw pre-query the predicate is
`plantaludum_unaccent(upper(name)) LIKE ...`, and the index mirrors it.

### If `CREATE EXTENSION` is refused on the target environment

Both `pg_trgm` and `unaccent` are trusted extensions since PostgreSQL 13, so
the database owner can usually install them; some managed platforms still
restrict extensions. When installation is refused:

- the extension changeset fails and stays unapplied, and the later changesets
  of the same changelog (function, index) do not run either;
- **the search endpoint then fails** (`plantaludum_unaccent` does not exist and
  the raw pre-query calls it). This is not a silent degradation: the schema and
  the deployed code must agree, so a refused extension is a deployment decision,
  not something to skip quietly;
- to keep search working **without accent folding**, create the wrapper as an
  identity function instead of installing `unaccent`:

  ```sql
  CREATE OR REPLACE FUNCTION plantaludum_unaccent(value text)
  RETURNS text LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
  AS $$ SELECT value $$;
  ```

  and keep the index on `plantaludum_unaccent(upper(name))` (it then behaves
  like the earlier `upper(name)` index). Search matches on case and text but
  not accents, and no deployment is blocked on an extension;
- the alternative — dropping the accent-aware filter and going back to the
  Criteria `LIKE` — is a code change, not a migration-only fallback.

Do not replace the extensions with a divergent application-level definition of
“unaccented”; one definition, in SQL, keeps the column and the term in sync.

`unaccent()` is **STABLE**, so PostgreSQL refuses it in an index expression.
The wrapper is the standard workaround:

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
dictionary — adding or changing mappings — silently invalidates the trigram
index built on the wrapper. Any dictionary change must be paired with a
`REINDEX` of `idx_quiz_name_trgm` (or a drop/recreate), in the same migration,
and the index expression must stay in sync with the predicate in
`QuizPersistenceAdapter`.

The filter itself is a raw pre-query, because Spring Data Criteria cannot call
a function:

```sql
SELECT id FROM quiz
WHERE plantaludum_unaccent(upper(name))
      LIKE '%' || plantaludum_unaccent(upper(:pattern)) || '%'
```

`escapeLike` still runs on the term before binding, so `%`, `_` and `\` stay
literal; the `%` characters added by the concatenation stay wildcards.

Migration privileges are the same as for `pg_trgm`: `unaccent` is trusted since
PostgreSQL 13. If it cannot be installed, use the identity-wrapper fallback
described above: the schema must still provide `plantaludum_unaccent`, because
the search pre-query calls it unconditionally.


