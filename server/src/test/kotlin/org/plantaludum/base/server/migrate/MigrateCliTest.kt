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
}
