package org.plantaludum.base.server.migrate

import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.ResourceLock
import org.junit.jupiter.api.parallel.Resources
import org.plantaludum.base.test.TestPostgres
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.io.ByteArrayOutputStream
import java.io.PrintStream

/**
 * The `migrate` command as `main` runs it, against an empty PostgreSQL per test: the command is
 * the only thing that creates the schema here.
 */
@ResourceLock(Resources.SYSTEM_OUT)
@ResourceLock(Resources.SYSTEM_ERR)
class MigrateCliTest {

    private class Run(val exit: Int, val out: String, val err: String)

    private fun emptyDatabase(): PostgreSQLContainer<*> = TestPostgres.start()

    private fun migrate(postgres: PostgreSQLContainer<*>, vararg arguments: String, changelog: String? = null): Run {
        val springArguments = TestPostgres.datasourceArguments(postgres) +
            listOfNotNull(changelog?.let { "--spring.liquibase.change-log=classpath:$it" })
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val previousOut = System.out
        val previousErr = System.err
        System.setOut(PrintStream(out, true))
        System.setErr(PrintStream(err, true))
        try {
            val exit = runMigrateCli(arrayOf(*arguments), springArguments)
            return Run(exit, out.toString(), err.toString())
        } finally {
            System.setOut(previousOut)
            System.setErr(previousErr)
        }
    }

    private fun jdbc(postgres: PostgreSQLContainer<*>) =
        JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))

    private fun JdbcTemplate.tableExists(name: String): Boolean =
        queryForObject("select to_regclass(?) is not null", Boolean::class.java, name)!!

    private fun JdbcTemplate.appliedChangeSets(): Int =
        queryForObject("select count(*) from databasechangelog", Int::class.java)!!

    @Test
    fun `migrate creates the schema on an empty database and exits 0`() {
        emptyDatabase().use { postgres ->
            val run = migrate(postgres)

            run.exit shouldBe 0
            val jdbc = jdbc(postgres)
            listOf("taxon", "observation", "quiz", "user_profile", "feedback", "seeder_history").forEach {
                jdbc.tableExists(it) shouldBe true
            }
            run.out shouldContain "applied_count  ${jdbc.appliedChangeSets()}"
        }
    }

    @Test
    fun `a second migrate changes nothing and exits 0`() {
        emptyDatabase().use { postgres ->
            migrate(postgres).exit shouldBe 0
            val jdbc = jdbc(postgres)
            val applied = jdbc.appliedChangeSets()
            val lastExecution = jdbc.queryForObject("select max(dateexecuted) from databasechangelog", java.sql.Timestamp::class.java)

            val second = migrate(postgres)

            second.exit shouldBe 0
            second.out shouldContain "applied_count  0"
            jdbc.appliedChangeSets() shouldBe applied
            jdbc.queryForObject("select max(dateexecuted) from databasechangelog", java.sql.Timestamp::class.java) shouldBe lastExecution
        }
    }

    @Test
    fun `migrate status lists the pending changes without applying them`() {
        emptyDatabase().use { postgres ->
            val status = migrate(postgres, "status")

            status.exit shouldBe 0
            status.out shouldContain "pending   "
            status.out shouldNotContain "pending_count  0"
            jdbc(postgres).tableExists("taxon") shouldBe false
        }
    }

    @Test
    fun `migrate status lists nothing on an up-to-date database`() {
        emptyDatabase().use { postgres ->
            migrate(postgres).exit shouldBe 0

            val status = migrate(postgres, "status")

            status.exit shouldBe 0
            status.out.lines().filter { it.isNotBlank() } shouldBe listOf("pending_count  0")
        }
    }

    @Test
    fun `a failing change set exits non-zero and names the change`() {
        emptyDatabase().use { postgres ->
            val run = migrate(postgres, changelog = "db/changelog-test/failing.yaml")

            run.exit shouldNotBe 0
            run.err shouldContain "FAILED"
            run.err shouldContain "migrate-test-2-failing"
            val jdbc = jdbc(postgres)
            jdbc.tableExists("migrate_test_valid") shouldBe true
            jdbc.appliedChangeSets() shouldBeGreaterThan 0
        }
    }

    @Test
    fun `rollback of one change set reverts it and status lists it as pending`() {
        emptyDatabase().use { postgres ->
            migrate(postgres, changelog = ROLLBACK_CHANGELOG).exit shouldBe 0

            val rollback = migrate(postgres, "rollback", "--count", "1", changelog = ROLLBACK_CHANGELOG)

            rollback.exit shouldBe 0
            rollback.out.lines().filter { it.isNotBlank() } shouldBe listOf(
                "rolled_back   migrate-test-rollback-2 (db/changelog-test/rollback.yaml)",
                "rolled_back_count  1",
            )
            val jdbc = jdbc(postgres)
            jdbc.tableExists("migrate_test_second") shouldBe false
            jdbc.tableExists("migrate_test_first") shouldBe true
            val status = migrate(postgres, "status", changelog = ROLLBACK_CHANGELOG)
            status.out.lines().filter { it.isNotBlank() } shouldBe listOf(
                "pending   migrate-test-rollback-2 (db/changelog-test/rollback.yaml)",
                "pending_count  1",
            )
        }
    }

    @Test
    fun `rollback of several change sets starts with the latest`() {
        emptyDatabase().use { postgres ->
            migrate(postgres, changelog = ROLLBACK_CHANGELOG).exit shouldBe 0

            val rollback = migrate(postgres, "rollback", "--count", "2", changelog = ROLLBACK_CHANGELOG)

            rollback.exit shouldBe 0
            rollback.out.lines().filter { it.isNotBlank() } shouldBe listOf(
                "rolled_back   migrate-test-rollback-2 (db/changelog-test/rollback.yaml)",
                "rolled_back   migrate-test-rollback-1 (db/changelog-test/rollback.yaml)",
                "rolled_back_count  2",
            )
            jdbc(postgres).appliedChangeSets() shouldBe 0
        }
    }

    @Test
    fun `migrate applies a rolled back change set again`() {
        emptyDatabase().use { postgres ->
            migrate(postgres, changelog = ROLLBACK_CHANGELOG).exit shouldBe 0
            migrate(postgres, "rollback", "--count", "1", changelog = ROLLBACK_CHANGELOG).exit shouldBe 0

            val again = migrate(postgres, changelog = ROLLBACK_CHANGELOG)

            again.exit shouldBe 0
            again.out shouldContain "applied   migrate-test-rollback-2"
            again.out shouldContain "applied_count  1"
            jdbc(postgres).tableExists("migrate_test_second") shouldBe true
        }
    }

    @Test
    fun `a failing rollback exits non-zero and names the change set`() {
        emptyDatabase().use { postgres ->
            migrate(postgres, changelog = FAILING_ROLLBACK_CHANGELOG).exit shouldBe 0

            val rollback = migrate(postgres, "rollback", "--count", "2", changelog = FAILING_ROLLBACK_CHANGELOG)

            rollback.exit shouldNotBe 0
            rollback.err shouldContain "FAILED"
            rollback.err shouldContain "migrate-test-rollback-2-failing"
            rollback.out shouldContain "rolled_back_count  0"
            val jdbc = jdbc(postgres)
            jdbc.tableExists("migrate_test_second") shouldBe true
            jdbc.appliedChangeSets() shouldBe 2
        }
    }

    @Test
    fun `rollback refuses a missing or invalid count and leaves the schema unchanged`() {
        emptyDatabase().use { postgres ->
            migrate(postgres, changelog = ROLLBACK_CHANGELOG).exit shouldBe 0
            val jdbc = jdbc(postgres)

            listOf(
                arrayOf("rollback"),
                arrayOf("rollback", "--count", "0"),
                arrayOf("rollback", "--count", "-1"),
                arrayOf("rollback", "--count", "one"),
                arrayOf("rollback", "--count", "3"),
            ).forEach { arguments ->
                val refused = migrate(postgres, *arguments, changelog = ROLLBACK_CHANGELOG)

                refused.exit shouldNotBe 0
                refused.out shouldNotContain "rolled_back   "
                jdbc.appliedChangeSets() shouldBe 2
                jdbc.tableExists("migrate_test_first") shouldBe true
                jdbc.tableExists("migrate_test_second") shouldBe true
            }
        }
    }

    @Test
    fun `rollback above the number of applied change sets says that nothing was rolled back`() {
        emptyDatabase().use { postgres ->
            migrate(postgres, changelog = ROLLBACK_CHANGELOG).exit shouldBe 0

            val refused = migrate(postgres, "rollback", "--count", "3", changelog = ROLLBACK_CHANGELOG)

            refused.exit shouldNotBe 0
            refused.err shouldContain "cannot roll back 3 change sets: the database has 2 applied"
        }
    }

    private companion object {
        const val ROLLBACK_CHANGELOG = "db/changelog-test/rollback.yaml"
        const val FAILING_ROLLBACK_CHANGELOG = "db/changelog-test/failing-rollback.yaml"
    }
}
