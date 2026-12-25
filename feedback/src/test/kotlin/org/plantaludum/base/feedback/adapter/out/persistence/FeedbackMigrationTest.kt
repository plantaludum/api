package org.plantaludum.base.feedback.adapter.out.persistence

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.Test
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager

/** Uses its own container because the one of the adapter test is already migrated. */
class FeedbackMigrationTest {

    private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
    private val changelog = "db/changelog/feedback/db.changelog-feedback.yaml"

    private fun Connection.tables(): Set<String> =
        createStatement().executeQuery(
            "SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename NOT LIKE 'databasechangelog%'",
        ).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toSet() }

    private fun Connection.columns(): Map<String, Pair<String, String>> =
        createStatement().executeQuery(
            "SELECT column_name, data_type, is_nullable FROM information_schema.columns WHERE table_name = 'feedback'",
        ).use { rs ->
            generateSequence { if (rs.next()) rs.getString(1) to (rs.getString(2) to rs.getString(3)) else null }.toMap()
        }

    // On a connection of its own: Liquibase turns auto-commit off on its connection, where a
    // refused insert would abort the transaction of the migration.
    private fun insert(status: String, message: String?, lease: String = "NULL, NULL") =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { c ->
            c.createStatement().executeUpdate(
                "INSERT INTO feedback (id, type, status, message, created_at, next_attempt_at, lease_token, lease_until) " +
                    "VALUES (gen_random_uuid()::text, 'bug', '$status', ${message?.let { m -> "'$m'" } ?: "NULL"}, now(), now(), $lease)",
            )
        }

    @Test
    fun `migrates, rolls back and migrates again`() {
        try {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { c ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(c))
                val lb = Liquibase(changelog, ClassLoaderResourceAccessor(), database)

                lb.update(Contexts())
                assertThat(c.columns()).isEqualTo(
                    mapOf(
                        "id" to ("character varying" to "NO"),
                        "type" to ("character varying" to "NO"),
                        "status" to ("character varying" to "NO"),
                        "message" to ("text" to "YES"),
                        "contact_email" to ("character varying" to "YES"),
                        "app_version" to ("character varying" to "YES"),
                        "platform" to ("character varying" to "YES"),
                        "os_version" to ("character varying" to "YES"),
                        "device_model" to ("character varying" to "YES"),
                        "language" to ("character varying" to "YES"),
                        "environment" to ("character varying" to "YES"),
                        "created_at" to ("timestamp with time zone" to "NO"),
                        "forwarded_at" to ("timestamp with time zone" to "YES"),
                        "tracker_issue_id" to ("character varying" to "YES"),
                        "attempts" to ("integer" to "NO"),
                        "next_attempt_at" to ("timestamp with time zone" to "NO"),
                        "lease_token" to ("uuid" to "YES"),
                        "lease_until" to ("timestamp with time zone" to "YES"),
                    ),
                )
                val index = c.createStatement().executeQuery("SELECT indexdef FROM pg_indexes WHERE indexname = 'feedback_due'")
                    .use { rs -> rs.next(); rs.getString(1) }
                assertThat(index).contains("(next_attempt_at, id)")
                assertThat(index).contains("WHERE ((status)::text = 'pending'::text)")

                insert("pending", "A message of enough length.")
                assertFailure { insert("forwarded", "A message that must be erased.") }
                assertFailure { insert("pending", "A lease with a token only.", lease = "gen_random_uuid(), NULL") }
                assertFailure { insert("unknown", null) }
                insert("forwarded", null)

                lb.rollback(1, "")
                assertThat(c.tables()).doesNotContain("feedback")

                lb.update(Contexts())
                assertThat(c.tables()).contains("feedback")
                assertThat(lb.listUnrunChangeSets(Contexts(), null).isEmpty()).isTrue()
            }
        } finally {
            postgres.stop()
        }
    }
}
