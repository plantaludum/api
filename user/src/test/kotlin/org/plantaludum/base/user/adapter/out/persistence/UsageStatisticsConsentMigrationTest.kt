package org.plantaludum.base.user.adapter.out.persistence

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import liquibase.Contexts
import liquibase.LabelExpression
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.Test
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager

/**
 * Uses its own container because the shared one of the adapter tests is already migrated. The
 * rollback runs on the module-local user changelog, where this changeSet is the last one applied.
 */
class UsageStatisticsConsentMigrationTest {

    private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
    private val changelog = "db/changelog/user/db.changelog-user.yaml"

    // The changeSets after this one are left out, so that rollback(1) targets it.
    private val labels = LabelExpression("!user-avatar")

    private fun Connection.tables(): Set<String> =
        createStatement().executeQuery(
            "SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename NOT LIKE 'databasechangelog%'",
        ).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toSet() }

    private fun Connection.columns(): Map<String, Pair<String, String>> =
        createStatement().executeQuery(
            "SELECT column_name, data_type, is_nullable FROM information_schema.columns " +
                "WHERE table_name = 'usage_statistics_consent'",
        ).use { rs ->
            generateSequence { if (rs.next()) rs.getString(1) to (rs.getString(2) to rs.getString(3)) else null }.toMap()
        }

    @Test
    fun `migrates, rolls back its changeset only, and migrates again`() {
        try {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { c ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(c))
                val lb = Liquibase(changelog, ClassLoaderResourceAccessor(), database)

                lb.update(Contexts(), labels)
                assertThat(c.columns()).isEqualTo(
                    mapOf(
                        "user_id" to ("character varying" to "NO"),
                        "accepted" to ("boolean" to "NO"),
                        "answered_at" to ("timestamp with time zone" to "NO"),
                    ),
                )
                val foreignKeys = c.createStatement().executeQuery(
                    "SELECT count(*) FROM information_schema.table_constraints " +
                        "WHERE table_name = 'usage_statistics_consent' AND constraint_type = 'FOREIGN KEY'",
                ).use { rs -> rs.next(); rs.getInt(1) }
                assertThat(foreignKeys).isEqualTo(0)

                lb.rollback(1, "")
                assertThat(c.tables()).doesNotContain("usage_statistics_consent")
                assertThat(c.tables()).contains("user_profile")

                lb.update(Contexts(), labels)
                assertThat(c.tables()).contains("usage_statistics_consent")
                assertThat(lb.listUnrunChangeSets(Contexts(), labels).isEmpty()).isTrue()
            }
        } finally {
            postgres.stop()
        }
    }
}
