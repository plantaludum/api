# Seeder System Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add per-module, replayable database seeders (DEV/PROD) driven by a Picocli CLI, using Spring Data JDBC, with `quiz` as the demo module.

**Architecture:** A tiny `Seeder` SPI in `common` (interface + `SeederType` + a shared kotlin-faker `Faker` bean). Each module contributes `Seeder` beans under `adapter/out/persistence/seeders/`, using its own repositories/`JdbcAggregateOperations`. `server` (the composition root that already depends on every module) owns the `seeder_history` table, the `SeederRunner`, and the Picocli commands; `main()` dispatches a leading `seed` arg to a non-web Spring context. A `./seed` bash wrapper runs the built jar.

**Tech Stack:** Kotlin, Spring Boot 4, Maven modulith, Spring Data JDBC, Liquibase (manual, via `liquibase-maven-plugin`), Picocli (`picocli-spring-boot-starter`), kotlin-faker, Testcontainers + assertk (tests).

## Global Constraints

- Kotlin, `internal` visibility for module-scoped classes (matches existing adapters). Seeder impls in a module are `internal`.
- Liquibase does **not** run at app startup (Spring Boot 4 removed autoconfig). Schema, including `seeder_history`, is applied out-of-process by `liquibase-maven-plugin` / manually. Seeders touch **data only**; the table is a Liquibase changeset.
- `common` = contracts, each module = implementations, `server` = orchestration. Do not add cross-module implementation dependencies. Cross-module references (if ever needed) go through published `*-api` contracts, never another module's persistence.
- `--type` defaults to `dev`. `SeederType` = `DEV | PROD`; only a `DEV` seeder ships in this slice.
- Version props (add to root `pom.xml`): `picocli.version=4.7.6`, `kotlin-faker.version=1.16.0`.
- Seeder identity is `"$module:$name"`, e.g. `quiz:demo-quizzes`.
- Commit steps below follow the repo's convention; committing/branching is at the maintainer's discretion (do not push).

## File Structure

Created:
- `common/.../common/seeder/Seeder.kt` — `SeederType` enum + `Seeder` interface.
- `common/.../common/seeder/SeederFakerConfig.kt` — lazy `Faker` bean (`Locale("fr")`).
- `server/.../server/seeder/SeederHistory.kt` — `SeederHistoryEntity` + `SeederHistoryRepository`.
- `server/.../server/seeder/SeederRunner.kt` — runner + `SeedResult`/`SeederStatus`/`SeedAction`.
- `server/.../server/seeder/SeederConfig.kt` — `@EnableJdbcRepositories` for the server package.
- `server/.../server/seeder/SeedCommands.kt` — Picocli `seed` command + subcommands + type converter.
- `server/src/main/resources/db/changelog/seeder/db.changelog-seeder.yaml` — `seeder_history` table.
- `quiz/.../quiz/adapter/out/persistence/seeders/DemoQuizzesSeeder.kt` — demo DEV seeder.
- `server/src/test/kotlin/.../server/seeder/SeederTestSupport.kt` — Testcontainers base (web NONE).
- `server/src/test/kotlin/.../server/seeder/SeederRunnerTest.kt`
- `server/src/test/kotlin/.../server/seeder/SeedCliTest.kt`
- `server/src/test/kotlin/.../server/seeder/DemoQuizzesSeederTest.kt`
- `seed` — bash wrapper at repo root.
- `docs/seeders.md` — usage.

Modified:
- `pom.xml` — version properties.
- `common/pom.xml` — kotlin-faker dependency.
- `server/pom.xml` — picocli-spring-boot-starter dependency.
- `server/src/main/resources/db/changelog/db.changelog-master.yaml` — include seeder changelog.
- `server/.../server/PlantaludumApplication.kt` — `seed` dispatch in `main()`.
- `quiz/src/test/kotlin/.../quiz/arch/DependencyRuleTests.kt` — seeder naming ArchUnit rule.

---

### Task 1: `Seeder` SPI + `Faker` bean in `common`

**Files:**
- Create: `common/src/main/kotlin/org/plantaludum/common/seeder/Seeder.kt`
- Create: `common/src/main/kotlin/org/plantaludum/common/seeder/SeederFakerConfig.kt`
- Modify: `pom.xml` (version props), `common/pom.xml` (dependency)
- Test: `common/src/test/kotlin/org/plantaludum/common/seeder/SeederTest.kt`

**Interfaces:**
- Produces: `enum class SeederType { DEV, PROD }`; `interface Seeder { val module: String; val name: String; val type: SeederType; val order: Int; fun up(); fun down(); val id: String /* "$module:$name" */ }`; a Spring `@Bean fun faker(): io.github.serpro69.kfaker.Faker`.

- [ ] **Step 1: Add version properties to root `pom.xml`**

In `pom.xml`, inside `<properties>` (next to `springdoc.version`), add:

```xml
<picocli.version>4.7.6</picocli.version>
<kotlin-faker.version>1.16.0</kotlin-faker.version>
```

- [ ] **Step 2: Add kotlin-faker to `common/pom.xml`**

In `common/pom.xml`, inside `<dependencies>`, add:

```xml
<dependency>
    <groupId>io.github.serpro69</groupId>
    <artifactId>kotlin-faker</artifactId>
    <version>${kotlin-faker.version}</version>
</dependency>
```

- [ ] **Step 3: Write the failing test**

Create `common/src/test/kotlin/org/plantaludum/common/seeder/SeederTest.kt`:

```kotlin
package org.plantaludum.common.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import io.github.serpro69.kfaker.faker
import org.junit.jupiter.api.Test

class SeederTest {

    private class SampleSeeder : Seeder {
        override val module = "quiz"
        override val name = "demo-quizzes"
        override val type = SeederType.DEV
        override val order = 30
        override fun up() {}
        override fun down() {}
    }

    @Test
    fun `id combines module and name`() {
        assertThat(SampleSeeder().id).isEqualTo("quiz:demo-quizzes")
    }

    @Test
    fun `faker generates french data`() {
        val faker = faker { fakerConfig { locale = "fr" } }
        assertThat(faker.name.name()).isNotEmpty()
    }
}
```

- [ ] **Step 4: Run test to verify it fails**

Run: `mvn -q -pl common test -Dtest=SeederTest`
Expected: FAIL — `Seeder` / `SeederType` unresolved (compilation error).

- [ ] **Step 5: Create the SPI**

Create `common/src/main/kotlin/org/plantaludum/common/seeder/Seeder.kt`:

```kotlin
package org.plantaludum.common.seeder

/** Whether a seeder produces fake local-dev data or fixed reference data for production. */
enum class SeederType { DEV, PROD }

/**
 * A unit of database seed data owned by a bounded context. Implementations live in the owning
 * module's `adapter/out/persistence/seeders/` package and are Spring beans; [SeederRunner] in
 * `server` discovers and orchestrates them. [up] inserts data, [down] removes exactly what [up]
 * created. Both run at the CLI framework boundary, so throwing on failure is expected — the
 * runner wraps each call in a transaction.
 */
interface Seeder {
    /** Owning bounded context, e.g. "quiz". */
    val module: String

    /** Kebab-case descriptor unique within the module, e.g. "demo-quizzes". */
    val name: String

    val type: SeederType

    /** Lower runs first (and reverses on `down`); use to satisfy cross-module ordering. */
    val order: Int

    fun up()
    fun down()

    /** Stable identity, e.g. "quiz:demo-quizzes". */
    val id: String get() = "$module:$name"
}
```

- [ ] **Step 6: Create the Faker bean**

Create `common/src/main/kotlin/org/plantaludum/common/seeder/SeederFakerConfig.kt`:

```kotlin
package org.plantaludum.common.seeder

import io.github.serpro69.kfaker.Faker
import io.github.serpro69.kfaker.faker
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Lazy

/**
 * Shared French-locale fake-data generator for DEV seeders. Lazy so it is only built when a
 * seeder actually injects it — it never loads its dictionaries during a normal app boot.
 */
@Configuration
class SeederFakerConfig {
    @Bean
    @Lazy
    fun faker(): Faker = faker { fakerConfig { locale = "fr" } }
}
```

`SeederFakerConfig` is picked up by `CommonConfig`'s existing `@ComponentScan("org.plantaludum.common")`, so every module that imports `CommonConfig` gets the `Faker` bean.

- [ ] **Step 7: Run tests to verify they pass**

Run: `mvn -q -pl common test -Dtest=SeederTest`
Expected: PASS (2 tests).

- [ ] **Step 8: Commit**

```bash
git add pom.xml common/pom.xml common/src/main/kotlin/org/plantaludum/common/seeder common/src/test/kotlin/org/plantaludum/common/seeder
git commit -m "feat(seeder): add Seeder SPI and faker bean in common"
```

---

### Task 2: `seeder_history` table + entity/repository in `server`

**Files:**
- Create: `server/src/main/resources/db/changelog/seeder/db.changelog-seeder.yaml`
- Modify: `server/src/main/resources/db/changelog/db.changelog-master.yaml`
- Create: `server/src/main/kotlin/org/plantaludum/base/server/seeder/SeederHistory.kt`
- Create: `server/src/main/kotlin/org/plantaludum/base/server/seeder/SeederConfig.kt`
- Create: `server/src/test/kotlin/org/plantaludum/base/server/seeder/SeederTestSupport.kt`
- Test: `server/src/test/kotlin/org/plantaludum/base/server/seeder/SeederHistoryRepositoryTest.kt`

**Interfaces:**
- Produces: `data class SeederHistoryEntity(@Id val id: String, val type: String, val appliedAt: LocalDateTime)`; `interface SeederHistoryRepository : CrudRepository<SeederHistoryEntity, String>`; `abstract class SeederTestSupport` (Testcontainers, web NONE).

- [ ] **Step 1: Create the Liquibase changeset**

Create `server/src/main/resources/db/changelog/seeder/db.changelog-seeder.yaml`:

```yaml
databaseChangeLog:
  - changeSet:
      id: seeder-history-1
      author: celestin.besson
      changes:
        - createTable:
            tableName: seeder_history
            columns:
              - column:
                  # Seeder identity, e.g. "quiz:demo-quizzes".
                  name: id
                  type: VARCHAR(255)
                  constraints:
                    primaryKey: true
                    nullable: false
              - column:
                  name: type
                  type: VARCHAR(20)
                  constraints:
                    nullable: false
              - column:
                  name: applied_at
                  type: TIMESTAMP
                  constraints:
                    nullable: false
```

- [ ] **Step 2: Include it from the master changelog**

In `server/src/main/resources/db/changelog/db.changelog-master.yaml`, add a new include (after the existing ones):

```yaml
  - include:
      file: db/changelog/seeder/db.changelog-seeder.yaml
```

- [ ] **Step 3: Create the Testcontainers base**

Create `server/src/test/kotlin/org/plantaludum/base/server/seeder/SeederTestSupport.kt`. It mirrors `BaseWebTest`'s eager container + manual Liquibase, but with no web server:

```kotlin
package org.plantaludum.base.server.seeder

import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.test.BaseWebTest
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(
    classes = [PlantaludumApplication::class, BaseWebTest.FakeSecurityConfig::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
abstract class SeederTestSupport {

    companion object {
        @JvmStatic
        val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:16-alpine").apply { start() }

        @DynamicPropertySource
        @JvmStatic
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgres::getJdbcUrl)
            registry.add("spring.datasource.username", postgres::getUsername)
            registry.add("spring.datasource.password", postgres::getPassword)
        }

        @JvmStatic
        @BeforeAll
        fun runMigrations() {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/db.changelog-master.yaml", ClassLoaderResourceAccessor(), database)
                    .update(Contexts())
            }
        }
    }
}
```

- [ ] **Step 4: Write the failing test**

Create `server/src/test/kotlin/org/plantaludum/base/server/seeder/SeederHistoryRepositoryTest.kt`:

```kotlin
package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import java.time.LocalDateTime

class SeederHistoryRepositoryTest : SeederTestSupport() {

    @Autowired lateinit var repository: SeederHistoryRepository
    @Autowired lateinit var jdbc: JdbcAggregateOperations

    @Test
    fun `inserts and reads a history row`() {
        jdbc.insert(SeederHistoryEntity("quiz:demo-quizzes", "DEV", LocalDateTime.now()))

        assertThat(repository.existsById("quiz:demo-quizzes")).isTrue()
        assertThat(repository.findById("quiz:demo-quizzes").get().type).isEqualTo("DEV")

        repository.deleteById("quiz:demo-quizzes")
        assertThat(repository.existsById("quiz:demo-quizzes")).isEqualTo(false)
    }
}
```

- [ ] **Step 5: Run test to verify it fails**

Run: `mvn -q -pl server test -Dtest=SeederHistoryRepositoryTest`
Expected: FAIL — `SeederHistoryEntity` / `SeederHistoryRepository` unresolved.

- [ ] **Step 6: Create the entity + repository**

Create `server/src/main/kotlin/org/plantaludum/base/server/seeder/SeederHistory.kt`:

```kotlin
package org.plantaludum.base.server.seeder

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository
import java.time.LocalDateTime

/**
 * Bookkeeping row per applied seeder. [id] is the assigned seeder identity ("module:name"), never
 * DB-generated, so writers use `JdbcAggregateOperations.insert` rather than `save` (whose
 * insert-vs-update guess is ambiguous once the id is set).
 */
@Table("seeder_history")
data class SeederHistoryEntity(
    @Id val id: String,
    val type: String,
    val appliedAt: LocalDateTime,
)

@Repository
interface SeederHistoryRepository : CrudRepository<SeederHistoryEntity, String>
```

- [ ] **Step 7: Enable JDBC repositories for the server package**

Create `server/src/main/kotlin/org/plantaludum/base/server/seeder/SeederConfig.kt`:

```kotlin
package org.plantaludum.base.server.seeder

import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories

/** Registers the seeder-history repository; module repositories are enabled by their own configs. */
@Configuration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.server.seeder"])
class SeederConfig
```

`SeederConfig` is under `org.plantaludum.base.server`, already component-scanned by `PlantaludumApplication`.

- [ ] **Step 8: Run test to verify it passes**

Run: `mvn -q -pl server test -Dtest=SeederHistoryRepositoryTest`
Expected: PASS.

- [ ] **Step 9: Commit**

```bash
git add server/src/main/resources/db/changelog server/src/main/kotlin/org/plantaludum/base/server/seeder server/src/test/kotlin/org/plantaludum/base/server/seeder
git commit -m "feat(seeder): add seeder_history table, entity and repository"
```

---

### Task 3: `SeederRunner`

**Files:**
- Create: `server/src/main/kotlin/org/plantaludum/base/server/seeder/SeederRunner.kt`
- Test: `server/src/test/kotlin/org/plantaludum/base/server/seeder/SeederRunnerTest.kt`

**Interfaces:**
- Consumes: `Seeder`, `SeederType` (Task 1); `SeederHistoryEntity`, `SeederHistoryRepository` (Task 2).
- Produces:
  - `enum class SeedAction { APPLIED, SKIPPED, REVERTED, REPLAYED, PLANNED }`
  - `data class SeedResult(val id: String, val action: SeedAction)`
  - `data class SeederStatus(val id: String, val type: SeederType, val applied: Boolean)`
  - `class SeederRunner(seeders: List<Seeder>, history: SeederHistoryRepository, jdbc: JdbcAggregateOperations, transactionManager: PlatformTransactionManager)` with
    `fun up(type: SeederType, only: String? = null, dryRun: Boolean = false): List<SeedResult>`,
    `fun down(type: SeederType, only: String? = null, dryRun: Boolean = false): List<SeedResult>`,
    `fun replay(id: String): List<SeedResult>`,
    `fun status(type: SeederType): List<SeederStatus>`.

- [ ] **Step 1: Write the failing test**

Create `server/src/test/kotlin/org/plantaludum/base/server/seeder/SeederRunnerTest.kt`:

```kotlin
package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.transaction.PlatformTransactionManager

class SeederRunnerTest : SeederTestSupport() {

    @Autowired lateinit var history: SeederHistoryRepository
    @Autowired lateinit var jdbc: JdbcAggregateOperations
    @Autowired lateinit var transactionManager: PlatformTransactionManager

    private class FakeSeeder(override val type: SeederType) : Seeder {
        override val module = "test"
        override val name = "fake"
        override val order = 1
        var upCalls = 0
        var downCalls = 0
        override fun up() { upCalls++ }
        override fun down() { downCalls++ }
    }

    @BeforeEach
    fun clean() { history.deleteAll() }

    @Test
    fun `up applies once, skips the second time, down reverts`() {
        val fake = FakeSeeder(SeederType.DEV)
        val runner = SeederRunner(listOf(fake), history, jdbc, transactionManager)

        assertThat(runner.up(SeederType.DEV).single().action).isEqualTo(SeedAction.APPLIED)
        assertThat(fake.upCalls).isEqualTo(1)
        assertThat(history.existsById("test:fake")).isTrue()

        assertThat(runner.up(SeederType.DEV).single().action).isEqualTo(SeedAction.SKIPPED)
        assertThat(fake.upCalls).isEqualTo(1)

        assertThat(runner.down(SeederType.DEV).single().action).isEqualTo(SeedAction.REVERTED)
        assertThat(fake.downCalls).isEqualTo(1)
        assertThat(history.existsById("test:fake")).isFalse()
    }

    @Test
    fun `dry-run plans without applying`() {
        val fake = FakeSeeder(SeederType.DEV)
        val runner = SeederRunner(listOf(fake), history, jdbc, transactionManager)

        assertThat(runner.up(SeederType.DEV, dryRun = true).single().action).isEqualTo(SeedAction.PLANNED)
        assertThat(fake.upCalls).isEqualTo(0)
        assertThat(history.existsById("test:fake")).isFalse()
    }

    @Test
    fun `replay reverts then re-applies`() {
        val fake = FakeSeeder(SeederType.DEV)
        val runner = SeederRunner(listOf(fake), history, jdbc, transactionManager)

        runner.up(SeederType.DEV)
        assertThat(runner.replay("test:fake").single().action).isEqualTo(SeedAction.REPLAYED)
        assertThat(fake.downCalls).isEqualTo(1)
        assertThat(fake.upCalls).isEqualTo(2)
        assertThat(history.existsById("test:fake")).isTrue()
    }

    @Test
    fun `only filter targets a single seeder`() {
        val a = FakeSeeder(SeederType.DEV)
        val runner = SeederRunner(listOf(a), history, jdbc, transactionManager)

        assertThat(runner.up(SeederType.DEV, only = "does:not-exist")).isEqualTo(emptyList())
        assertThat(a.upCalls).isEqualTo(0)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl server test -Dtest=SeederRunnerTest`
Expected: FAIL — `SeederRunner` / `SeedAction` unresolved.

- [ ] **Step 3: Implement the runner**

Create `server/src/main/kotlin/org/plantaludum/base/server/seeder/SeederRunner.kt`:

```kotlin
package org.plantaludum.base.server.seeder

import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime

enum class SeedAction { APPLIED, SKIPPED, REVERTED, REPLAYED, PLANNED }

data class SeedResult(val id: String, val action: SeedAction)

data class SeederStatus(val id: String, val type: SeederType, val applied: Boolean)

/**
 * Orchestrates the [Seeder] beans discovered across all modules against the [SeederHistoryEntity]
 * ledger. Each `up`/`down` runs in its own transaction so a failing seeder rolls back cleanly and
 * leaves no orphan history row.
 */
@Component
class SeederRunner(
    private val seeders: List<Seeder>,
    private val history: SeederHistoryRepository,
    private val jdbc: JdbcAggregateOperations,
    transactionManager: PlatformTransactionManager,
) {
    private val tx = TransactionTemplate(transactionManager)

    private fun appliedIds(): Set<String> = history.findAll().map { it.id }.toSet()

    private fun select(type: SeederType, only: String?): List<Seeder> =
        seeders.filter { it.type == type && (only == null || it.id == only) }

    fun up(type: SeederType, only: String? = null, dryRun: Boolean = false): List<SeedResult> {
        val applied = appliedIds()
        return select(type, only).sortedBy { it.order }.map { seeder ->
            when {
                seeder.id in applied -> SeedResult(seeder.id, SeedAction.SKIPPED)
                dryRun -> SeedResult(seeder.id, SeedAction.PLANNED)
                else -> {
                    tx.executeWithoutResult {
                        seeder.up()
                        jdbc.insert(SeederHistoryEntity(seeder.id, seeder.type.name, LocalDateTime.now()))
                    }
                    SeedResult(seeder.id, SeedAction.APPLIED)
                }
            }
        }
    }

    fun down(type: SeederType, only: String? = null, dryRun: Boolean = false): List<SeedResult> {
        val applied = appliedIds()
        return select(type, only).sortedByDescending { it.order }.map { seeder ->
            when {
                seeder.id !in applied -> SeedResult(seeder.id, SeedAction.SKIPPED)
                dryRun -> SeedResult(seeder.id, SeedAction.PLANNED)
                else -> {
                    tx.executeWithoutResult {
                        seeder.down()
                        history.deleteById(seeder.id)
                    }
                    SeedResult(seeder.id, SeedAction.REVERTED)
                }
            }
        }
    }

    fun replay(id: String): List<SeedResult> {
        val seeder = seeders.firstOrNull { it.id == id }
            ?: error("Unknown seeder: $id")
        tx.executeWithoutResult {
            if (history.existsById(id)) {
                seeder.down()
                history.deleteById(id)
            }
            seeder.up()
            jdbc.insert(SeederHistoryEntity(id, seeder.type.name, LocalDateTime.now()))
        }
        return listOf(SeedResult(id, SeedAction.REPLAYED))
    }

    fun status(type: SeederType): List<SeederStatus> {
        val applied = appliedIds()
        return seeders.filter { it.type == type }
            .sortedBy { it.order }
            .map { SeederStatus(it.id, it.type, it.id in applied) }
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl server test -Dtest=SeederRunnerTest`
Expected: PASS (4 tests).

- [ ] **Step 5: Commit**

```bash
git add server/src/main/kotlin/org/plantaludum/base/server/seeder/SeederRunner.kt server/src/test/kotlin/org/plantaludum/base/server/seeder/SeederRunnerTest.kt
git commit -m "feat(seeder): add SeederRunner orchestration"
```

---

### Task 4: Picocli CLI + `main()` dispatch

**Files:**
- Modify: `server/pom.xml` (picocli dependency)
- Create: `server/src/main/kotlin/org/plantaludum/base/server/seeder/SeedCommands.kt`
- Modify: `server/src/main/kotlin/org/plantaludum/base/server/PlantaludumApplication.kt`
- Test: `server/src/test/kotlin/org/plantaludum/base/server/seeder/SeedCliTest.kt`

**Interfaces:**
- Consumes: `SeederRunner`, `SeederType`.
- Produces: Spring beans `SeedCommand` (top-level `@Command(name="seed")`) and subcommands `up`/`down`/`replay`/`status`; a `picocli.CommandLine.IFactory` bean (from `picocli-spring-boot-starter`). `main()` runs the CLI when `args[0] == "seed"`.

- [ ] **Step 1: Add picocli to `server/pom.xml`**

In `server/pom.xml`, inside `<dependencies>`, add:

```xml
<dependency>
    <groupId>info.picocli</groupId>
    <artifactId>picocli-spring-boot-starter</artifactId>
    <version>${picocli.version}</version>
</dependency>
```

- [ ] **Step 2: Write the failing test**

Create `server/src/test/kotlin/org/plantaludum/base/server/seeder/SeedCliTest.kt`:

```kotlin
package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import picocli.CommandLine

class SeedCliTest : SeederTestSupport() {

    @Autowired lateinit var factory: CommandLine.IFactory
    @Autowired lateinit var seedCommand: SeedCommand

    @Test
    fun `status subcommand exits 0`() {
        val exit = CommandLine(seedCommand, factory).execute("status", "--type", "dev")
        assertThat(exit).isEqualTo(0)
    }

    @Test
    fun `up dry-run exits 0`() {
        val exit = CommandLine(seedCommand, factory).execute("up", "--dry-run")
        assertThat(exit).isEqualTo(0)
    }
}
```

- [ ] **Step 3: Run test to verify it fails**

Run: `mvn -q -pl server test -Dtest=SeedCliTest`
Expected: FAIL — `SeedCommand` unresolved / no `IFactory` bean.

- [ ] **Step 4: Implement the commands**

Create `server/src/main/kotlin/org/plantaludum/base/server/seeder/SeedCommands.kt`:

```kotlin
package org.plantaludum.base.server.seeder

import org.plantaludum.common.seeder.SeederType
import org.springframework.stereotype.Component
import picocli.CommandLine.Command
import picocli.CommandLine.ITypeConverter
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
import picocli.CommandLine.ParameterException
import picocli.CommandLine.Model.CommandSpec
import picocli.CommandLine.Spec
import java.util.concurrent.Callable

/** Parses `--type dev|prod` (case-insensitive) into [SeederType]. */
class SeederTypeConverter : ITypeConverter<SeederType> {
    override fun convert(value: String): SeederType = SeederType.valueOf(value.uppercase())
}

@Component
@Command(
    name = "seed",
    mixinStandardHelpOptions = true,
    description = ["Run, drop and replay database seeders."],
    subcommands = [
        SeedUpCommand::class,
        SeedDownCommand::class,
        SeedReplayCommand::class,
        SeedStatusCommand::class,
    ],
)
class SeedCommand : Runnable {
    @Spec lateinit var spec: CommandSpec
    override fun run() = throw ParameterException(spec.commandLine(), "Missing subcommand (up|down|replay|status)")
}

private fun printResults(results: List<SeedResult>) =
    results.forEach { println("${it.action.name.padEnd(9)} ${it.id}") }

@Component
@Command(name = "up", description = ["Apply seeders of a type that are not yet applied."])
class SeedUpCommand(private val runner: SeederRunner) : Callable<Int> {
    @Option(names = ["--type"], defaultValue = "dev", converter = [SeederTypeConverter::class])
    lateinit var type: SeederType
    @Option(names = ["--only"], description = ["Target a single seeder id, e.g. quiz:demo-quizzes."])
    var only: String? = null
    @Option(names = ["--dry-run"], description = ["Print what would run without applying."])
    var dryRun: Boolean = false

    override fun call(): Int {
        printResults(runner.up(type, only, dryRun))
        return 0
    }
}

@Component
@Command(name = "down", description = ["Revert applied seeders of a type."])
class SeedDownCommand(private val runner: SeederRunner) : Callable<Int> {
    @Option(names = ["--type"], defaultValue = "dev", converter = [SeederTypeConverter::class])
    lateinit var type: SeederType
    @Option(names = ["--only"]) var only: String? = null
    @Option(names = ["--dry-run"]) var dryRun: Boolean = false

    override fun call(): Int {
        printResults(runner.down(type, only, dryRun))
        return 0
    }
}

@Component
@Command(name = "replay", description = ["Revert then re-apply a single seeder."])
class SeedReplayCommand(private val runner: SeederRunner) : Callable<Int> {
    @Parameters(index = "0", paramLabel = "ID", description = ["Seeder id, e.g. quiz:demo-quizzes."])
    lateinit var id: String

    override fun call(): Int {
        printResults(runner.replay(id))
        return 0
    }
}

@Component
@Command(name = "status", description = ["List seeders of a type and whether they are applied."])
class SeedStatusCommand(private val runner: SeederRunner) : Callable<Int> {
    @Option(names = ["--type"], defaultValue = "dev", converter = [SeederTypeConverter::class])
    lateinit var type: SeederType

    override fun call(): Int {
        runner.status(type).forEach {
            println("${if (it.applied) "APPLIED" else "PENDING"} ${it.id}")
        }
        return 0
    }
}
```

- [ ] **Step 5: Dispatch `seed` from `main()`**

Modify `server/src/main/kotlin/org/plantaludum/base/server/PlantaludumApplication.kt` to intercept a leading `seed` arg. Replace the file body with:

```kotlin
package org.plantaludum.base.server

import org.plantaludum.base.server.config.ServerConfig
import org.plantaludum.base.server.seeder.SeedCommand
import org.springframework.boot.WebApplicationType
import org.springframework.boot.actuate.autoconfigure.endpoint.jmx.JmxEndpointAutoConfiguration
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.autoconfigure.jmx.JmxAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import picocli.CommandLine
import kotlin.system.exitProcess

@SpringBootApplication(
  scanBasePackages = ["org.plantaludum.base.server"],
  exclude = [JmxAutoConfiguration::class, JmxEndpointAutoConfiguration::class]
)
class PlantaludumApplication

fun main(args: Array<String>) {
  if (args.firstOrNull() == "seed") {
    exitProcess(runSeedCli(args.copyOfRange(1, args.size)))
  }

  val parent = SpringApplicationBuilder()
    .parent(PlantaludumApplication::class.java, ServerConfig::class.java)
    .web(WebApplicationType.SERVLET)

  parent.run(*args)
}

/** Boots the module graph without a web server and runs the Picocli `seed` command tree. */
private fun runSeedCli(seedArgs: Array<String>): Int {
  SpringApplicationBuilder(PlantaludumApplication::class.java, ServerConfig::class.java)
    .web(WebApplicationType.NONE)
    .run()
    .use { context ->
      val factory = context.getBean(CommandLine.IFactory::class.java)
      val command = context.getBean(SeedCommand::class.java)
      return CommandLine(command, factory).execute(*seedArgs)
    }
}
```

- [ ] **Step 6: Run test to verify it passes**

Run: `mvn -q -pl server test -Dtest=SeedCliTest`
Expected: PASS (2 tests).

- [ ] **Step 7: Commit**

```bash
git add server/pom.xml server/src/main/kotlin/org/plantaludum/base/server/seeder/SeedCommands.kt server/src/main/kotlin/org/plantaludum/base/server/PlantaludumApplication.kt server/src/test/kotlin/org/plantaludum/base/server/seeder/SeedCliTest.kt
git commit -m "feat(seeder): add picocli seed CLI and main dispatch"
```

---

### Task 5: `quiz` demo DEV seeder + ArchUnit rule

**Files:**
- Create: `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/seeders/DemoQuizzesSeeder.kt`
- Modify: `quiz/src/test/kotlin/org/plantaludum/base/quiz/arch/DependencyRuleTests.kt`
- Test: `server/src/test/kotlin/org/plantaludum/base/server/seeder/DemoQuizzesSeederTest.kt`

**Interfaces:**
- Consumes: `Seeder`, `SeederType`, injected `Faker` (Task 1); `SeederRunner` (Task 3); the module-internal `QuizEntity`, `QuizSpeciesRecord`, `QuizRepository`; `QuizType` (quiz-api), `QuizVisibility` (quiz domain), `UuidGenerator` (common).
- Produces: bean `quiz:demo-quizzes` (DEV, order 30) that inserts 10 quizzes with deterministic ids.

- [ ] **Step 1: Write the failing end-to-end test**

Create `server/src/test/kotlin/org/plantaludum/base/server/seeder/DemoQuizzesSeederTest.kt`:

```kotlin
package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate

class DemoQuizzesSeederTest : SeederTestSupport() {

    @Autowired lateinit var runner: SeederRunner
    @Autowired lateinit var jdbcTemplate: JdbcTemplate
    @Autowired lateinit var history: SeederHistoryRepository

    private fun quizCount(): Int = jdbcTemplate.queryForObject("select count(*) from quiz", Int::class.java)!!

    @BeforeEach
    fun clean() {
        runner.down(SeederType.DEV, only = "quiz:demo-quizzes")
        history.deleteAll()
    }

    @Test
    fun `up seeds quizzes, down removes them, replay restores them`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(10)

        runner.down(SeederType.DEV, only = "quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(0)

        runner.replay("quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(10)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl server test -Dtest=DemoQuizzesSeederTest`
Expected: FAIL — no seeder applied, `quizCount()` is 0 after `up`.

- [ ] **Step 3: Implement the demo seeder**

Create `quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/seeders/DemoQuizzesSeeder.kt`:

```kotlin
package org.plantaludum.base.quiz.adapter.out.persistence.seeders

import io.github.serpro69.kfaker.Faker
import org.plantaludum.base.quiz.adapter.out.persistence.QuizEntity
import org.plantaludum.base.quiz.adapter.out.persistence.QuizRepository
import org.plantaludum.base.quiz.adapter.out.persistence.QuizSpeciesRecord
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.common.persistence.UuidGenerator
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.ObjectProvider
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.util.UUID
import kotlin.random.Random

/**
 * DEV seeder: a handful of public user-registered quizzes with faked names and random GBIF-style
 * taxon ids. Quiz ids are deterministic (derived from the seeder id + index) so [down] removes
 * exactly what [up] inserted without a lookup. `author` / `taxonId` are plain identifier columns
 * with no FK here, so the fixture is self-contained and needs no other module seeded first.
 *
 * [Faker] is taken via [ObjectProvider] so its dictionaries load only when [up] actually runs —
 * `SeederRunner` collecting every `Seeder` at boot must not drag faker into a normal app start.
 */
@Component
internal class DemoQuizzesSeeder(
    private val fakerProvider: ObjectProvider<Faker>,
    private val jdbc: JdbcAggregateOperations,
    private val quizRepository: QuizRepository,
) : Seeder {

    override val module = "quiz"
    override val name = "demo-quizzes"
    override val type = SeederType.DEV
    override val order = 30

    private companion object {
        const val COUNT = 10
        const val SPECIES_PER_QUIZ = 5
    }

    private fun demoQuizIds(): List<String> =
        (1..COUNT).map { UUID.nameUUIDFromBytes("quiz:demo-quizzes:$it".toByteArray()).toString() }

    override fun up() {
        val faker = fakerProvider.getObject()
        val now = LocalDateTime.now()
        demoQuizIds().forEach { id ->
            // ponytail: dev fixture built straight as a QuizEntity. A seeder needing domain
            // invariants enforced can instead build via UserRegisteredQuiz.of(...) first.
            val species = (1..SPECIES_PER_QUIZ)
                .map { QuizSpeciesRecord(taxonId = Random.nextLong(1_000_000, 9_999_999)) }
                .toSet()
            jdbc.insert(
                QuizEntity(
                    id = id,
                    name = "Quiz ${faker.name.name()}",
                    type = QuizType.USER_REGISTERED.name,
                    visibility = QuizVisibility.GLOBAL.name,
                    author = UuidGenerator.nextId(),
                    assignedTo = null,
                    createdAt = now,
                    updatedAt = now,
                    species = species,
                ),
            )
        }
    }

    override fun down() {
        quizRepository.deleteAllById(demoQuizIds())
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl server test -Dtest=DemoQuizzesSeederTest`
Expected: PASS.

- [ ] **Step 5: Add the ArchUnit naming rule**

In `quiz/src/test/kotlin/org/plantaludum/base/quiz/arch/DependencyRuleTests.kt`, add the import and a new test inside the class:

```kotlin
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import org.plantaludum.common.seeder.Seeder
```

```kotlin
  @Test
  fun seederClassesFollowConvention() {
    classes()
      .that()
      .resideInAPackage("org.plantaludum.base.$module..seeders..")
      .should()
      .implement(Seeder::class.java)
      .andShould()
      .haveSimpleNameEndingWith("Seeder")
      .check(
        ClassFileImporter()
          .importPackages("org.plantaludum.base.$module..")
      )
  }
```

- [ ] **Step 6: Run the quiz arch + module tests**

Run: `mvn -q -pl quiz test -Dtest=DependencyRuleTests`
Expected: PASS (existing hexagonal rules still green — `seeders` is a sub-package of the already-allowed `adapter.out.persistence` — plus the new naming rule).

- [ ] **Step 7: Commit**

```bash
git add quiz/src/main/kotlin/org/plantaludum/base/quiz/adapter/out/persistence/seeders quiz/src/test/kotlin/org/plantaludum/base/quiz/arch/DependencyRuleTests.kt server/src/test/kotlin/org/plantaludum/base/server/seeder/DemoQuizzesSeederTest.kt
git commit -m "feat(quiz): add demo-quizzes dev seeder and seeder arch rule"
```

---

### Task 6: `./seed` wrapper + docs + smoke test

**Files:**
- Create: `seed` (repo root, executable)
- Create: `docs/seeders.md`

**Interfaces:**
- Consumes: the repackaged `server/target/server-*.jar` produced by `spring-boot-maven-plugin`.

- [ ] **Step 1: Create the wrapper script**

Create `seed` at the repo root:

```bash
#!/usr/bin/env bash
# Thin wrapper around the seeder CLI: `./seed up|down|replay|status ...`.
# Prerequisites: the target Postgres is up and its schema is migrated
# (`mvn -pl server liquibase:update` / the dev docker-compose stack).
set -euo pipefail

jar() { ls server/target/server-*.jar 2>/dev/null | grep -v -- '-sources' | head -n1; }

JAR="$(jar || true)"
if [[ -z "${JAR}" ]]; then
  echo "Building server jar..." >&2
  mvn -q -pl server -am package -DskipTests
  JAR="$(jar)"
fi

exec java -jar "${JAR}" seed "$@"
```

- [ ] **Step 2: Make it executable**

Run: `chmod +x seed`
Expected: no output.

- [ ] **Step 3: Write the usage doc**

Create `docs/seeders.md`:

```markdown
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
(`mvn -pl server liquibase:update`, or the `dev/` docker-compose stack).

```
./seed status                         # list dev seeders, applied vs pending
./seed up                             # apply pending DEV seeders (default type)
./seed up --type prod                 # apply PROD seeders
./seed up --only quiz:demo-quizzes    # just one
./seed up --dry-run                   # show the plan, change nothing
./seed replay quiz:demo-quizzes       # down then up a single seeder
./seed down                           # revert applied DEV seeders
```

## Adding a seeder

Create a `<Thing>Seeder` class in your module's
`adapter/out/persistence/seeders/` package implementing `Seeder`. Inject the
module's repositories / `JdbcAggregateOperations` (and the shared `Faker` bean
for DEV data). `up()` builds valid data — either straight as entities or via the
module's domain factories/workflows when invariant enforcement matters; make
`down()` remove exactly what `up()` created (deterministic ids help). Reference
other modules only through their `*-api` contracts.
```

- [ ] **Step 4: Smoke-test the CLI end to end**

Ensure the dev stack is up (`dev/docker-compose.yaml`) and the schema is migrated (`mvn -pl server liquibase:update`), then run:

Run: `./seed status`
Expected: builds the jar on first run, then prints `PENDING quiz:demo-quizzes`.

Run: `./seed up --only quiz:demo-quizzes` then `./seed status`
Expected: `APPLIED quiz:demo-quizzes`; `select count(*) from quiz` returns 10.

Run: `./seed down --only quiz:demo-quizzes`
Expected: reverts; `status` shows `PENDING` again.

- [ ] **Step 5: Commit**

```bash
git add seed docs/seeders.md
git commit -m "feat(seeder): add ./seed wrapper and usage docs"
```

---

## Final verification

- [ ] Run the full server test module: `mvn -q -pl server test`
- [ ] Run the quiz module tests: `mvn -q -pl quiz test`
- [ ] Confirm a normal (non-seed) boot is unaffected: `mvn -q -pl server -am package -DskipTests` then start the app without a `seed` arg — the web server boots as before.

## Notes / gotchas

- **CLI boot and Keycloak:** the seed CLI boots the module graph with `web(NONE)`. If the OAuth2 resource-server autoconfig tries to reach the Keycloak issuer-uri on startup and fails, run seeding with the `dev/` stack up (it runs Keycloak), or add an `spring.autoconfigure.exclude` for the resource-server autoconfig on the seed path. Tests avoid this via `BaseWebTest.FakeSecurityConfig`.
- **`seeder_history` must be migrated** before the CLI runs — it is part of the master changelog, applied by `liquibase-maven-plugin`, not at app startup.
- The demo seeder's `author`/`taxonId` are unconstrained identifier columns, so it needs no other module seeded first. A more realistic seeder would resolve real user/taxon ids via the `*-api` contracts.