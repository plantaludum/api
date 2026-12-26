# Testcontainers in this project

A short guide to what Testcontainers is, why the test suite uses it, and how to wire a new test
that needs PostgreSQL. For the Liquibase side of the story (why the schema does not appear by
itself), read `docs/liquibase-notes.md` first.

## What it is

[Testcontainers](https://testcontainers.com/) is a JVM library that starts real services in Docker
containers for the duration of a test, then throws them away. Instead of an in-memory stand-in
(H2, an embedded Postgres, a mock repository), the test talks to the same database engine and
version family that production runs, over a real JDBC connection, on a random port.

Two pieces matter:

- `PostgreSQLContainer` — a ready-made container definition: image, port, database name, user,
  password, and a readiness check that waits until Postgres actually accepts connections.
- JUnit 5 integration (`@Testcontainers` + `@Container`) — starts containers around the test class
  and stops them afterwards.

Testcontainers itself is a plain library; it only needs a Docker daemon it can talk to (Docker
Desktop, Colima, Rancher Desktop, or a CI Docker service).

## Why we use it

The dev stack (`dev/docker-compose.yaml`) runs Postgres on `localhost:5455`. Tests must not depend
on it:

- a developer's local database contains whatever was seeded or poked at last week;
- CI has no dev stack at all;
- two test runs in parallel would fight over the same schema.

A container gives every test class a private, empty database with the real schema applied, so the
suite is **hermetic**: same result on a laptop, in CI, and on a fresh clone.

## What is already in place

Nothing to add. The root `pom.xml` declares these test-scoped dependencies, inherited by every
module:

```xml
<dependency>
  <groupId>org.testcontainers</groupId>
  <artifactId>testcontainers</artifactId>
  <version>${testcontainers.version}</version> <!-- 2.0.3 -->
  <scope>test</scope>
</dependency>
<dependency>
  <groupId>org.testcontainers</groupId>
  <artifactId>testcontainers-junit-jupiter</artifactId>
  <version>${testcontainers.version}</version>
  <scope>test</scope>
</dependency>
<dependency>
  <groupId>org.testcontainers</groupId>
  <artifactId>testcontainers-postgresql</artifactId>
  <version>${testcontainers.version}</version>
  <scope>test</scope>
</dependency>
```

In Testcontainers 2.x the Postgres module is `testcontainers-postgresql` (it was
`org.testcontainers:postgresql` in 1.x). Do not add the old coordinates back.

## Minimal example: a module-local persistence test

`taxon`, `quiz`, `observation`, `user` persistence tests use this shape:

```kotlin
@Testcontainers
class SomePersistenceAdapterTest {

  companion object {
    @Container
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine")
  }

  @BeforeAll
  fun migrate() {
    DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
      val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
      // Module-local changelog: the master changelog is not on a module's test classpath.
      Liquibase("db/changelog/<module>/db.changelog-<module>.yaml", ClassLoaderResourceAccessor(), database)
        .update(Contexts())
    }
  }

  // ... tests use a DataSource pointed at postgres.jdbcUrl
}
```

## Full-context example: booting the whole application

`server` tests start the complete `PlantaludumApplication`, which means Spring must discover a
datasource *while building the context*. Two quirks apply, both documented in
`docs/liquibase-notes.md`:

1. **Start the container eagerly.** With a large `@Import` graph (all six module configs),
   `@Testcontainers`/`@Container` lifecycle callbacks can run *after* Spring has already evaluated
   datasource conditions, giving `Mapped port can only be obtained after the container is started`.
   Start it in the companion object instead.
2. **Run Liquibase yourself.** Spring Boot 4 no longer autoconfigures Liquibase, so
   `spring.liquibase.change-log` does nothing and the container has no tables.

`server/src/test/resources/application.yml` replaces the main `application.yml` on the test
classpath (same resource name), so it must supply `spring.datasource.*` itself — that is what
`@DynamicPropertySource` does below.

`server/src/test/kotlin/org/plantaludum/base/test/TestPostgres.kt` wraps all of this, so the tests
stay short:

```kotlin
// @SpringBootTest flavour (ApplicationTests, BaseWebTest, SeederTestSupport)
@SpringBootTest(classes = [PlantaludumApplication::class, FakeSecurityConfig::class])
class MyFullContextTest {

  companion object {
    @JvmStatic
    val postgres = TestPostgres.start()

    @DynamicPropertySource
    @JvmStatic
    fun properties(registry: DynamicPropertyRegistry) = TestPostgres.registerDatasource(registry, postgres)

    @JvmStatic
    @BeforeAll
    fun migrate() = TestPostgres.migrate(postgres)
  }
}
```

```kotlin
// SpringApplicationBuilder flavour: no Spring test context, so no @DynamicPropertySource.
// Command-line arguments are the only property source strong enough to beat application.yml.
val builder = SpringApplicationBuilder()
  .parent(PlantaludumApplication::class.java, ServerConfig::class.java, FakeSecurityConfig::class.java)
  .properties("server.port=0")
  .web(WebApplicationType.SERVLET)

parent = builder.run(*TestPostgres.datasourceArguments(postgres))
```

`FakeSecurityConfig` (`server/src/test/kotlin/org/plantaludum/base/test/`) supplies the
`JwtDecoder` bean: the app expects one from the Keycloak `issuer-uri`, which no test can reach.

## Pitfalls

- **Ryuk.** Testcontainers runs a helper container (`testcontainers/ryuk`) that removes containers
  and networks when the JVM exits. If it cannot start (unusual Docker setups, a locked-down
  daemon), the containers stay behind and startup fails. Check `docker ps -a | grep ryuk`, and
  either fix the Docker socket mount or set `TESTCONTAINERS_RYUK_DISABLED=true` for a one-off
  investigation only — leaks then become your problem.
- **Reuse.** `withReuse(true)` plus `testcontainers.reuse.enable=true` in
  `~/.testcontainers.properties` keeps one container alive between runs and makes local runs much
  faster. Do not commit it, do not enable it in CI: reused containers keep data, so tests would
  start seeing rows from a previous run.
- **Testcontainers is not the dev stack.** Never point a test at `localhost:5455`, and never start
  the compose file from a test. Both destroy hermeticity and make failures look like code bugs.
- **Testcontainers is not the module under test either.** Module persistence tests apply their own
  changelog; only `server` tests apply `db/changelog/db.changelog-master.yaml`. Pointing a
  module-local test at the master changelog fails with a missing-resource error.
- **Image tag.** The suite pins `postgres:17-alpine`, matching the major version of
  `dev/docker-compose.yaml` (`postgres:17`, Debian flavour). `TestPostgres.IMAGE` covers the
  `server` tests, but module persistence tests instantiate `PostgreSQLContainer` directly — when
  the tag moves, move all of them in the same commit. A mixed-version suite hides version-specific
  SQL problems.
- **First run is slow.** Images (`postgres:17-alpine`, `testcontainers/ryuk`) may need pulling.
  Subsequent runs are fast: a container starts in a couple of seconds.
- **One container per full-context test class.** Cheap, but not free. If you add many
  `@SpringBootTest` classes, consider sharing one container through a single `TestPostgres` holder
  and cleaning tables between classes — and accept the shared-state risk you are taking on.
- **The module APIs follow the context.** `ModuleApiRegistry` is static for the whole JVM, while
  Spring caches the contexts of the suite. In `server`, `ModuleApiIsolationListener` gives each test
  class the APIs of its own context, so the result does not depend on the order of the classes. That
  order comes from the file system, and differs between macOS and Linux.
- **Docker is a prerequisite.** Without a running daemon the tests fail with a connection error to
  `docker.sock`, not a domain error. Check `docker info` before blaming the code.

## How to run

```bash
# Whole reactor
mvn test

# Server suite (builds the modules it depends on)
mvn -pl server -am test

# One test class
mvn -pl server -am -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=org.plantaludum.base.ApplicationTests test
```

Add `-o` for an offline Maven run once the dependencies are cached. Verbose container logs are
available with `-Dorg.slf4j.simpleLogger.defaultLogLevel=debug` when a container will not start.
