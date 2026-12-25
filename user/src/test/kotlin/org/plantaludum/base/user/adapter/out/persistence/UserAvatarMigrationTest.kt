package org.plantaludum.base.user.adapter.out.persistence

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

/**
 * Uses its own container because the shared one of the adapter tests is already migrated. The
 * rollback runs on the module-local user changelog, where this changeSet is the last one.
 */
class UserAvatarMigrationTest {

    private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
    private val changelog = "db/changelog/user/db.changelog-user.yaml"

    private fun Connection.tables(): Set<String> =
        createStatement().executeQuery(
            "SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename NOT LIKE 'databasechangelog%'",
        ).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toSet() }

    private fun Connection.columns(): Map<String, Pair<String, String>> =
        createStatement().executeQuery(
            "SELECT column_name, data_type, is_nullable FROM information_schema.columns WHERE table_name = 'user_avatar'",
        ).use { rs ->
            generateSequence { if (rs.next()) rs.getString(1) to (rs.getString(2) to rs.getString(3)) else null }.toMap()
        }

    @Test
    fun `migrates, rolls back its changeset only, and migrates again`() {
        try {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { c ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(c))
                val lb = Liquibase(changelog, ClassLoaderResourceAccessor(), database)

                lb.update(Contexts())
                assertThat(c.columns()).isEqualTo(
                    mapOf(
                        "user_id" to ("character varying" to "NO"),
                        "seed" to ("character varying" to "NO"),
                        "style_version" to ("character varying" to "NO"),
                        "svg" to ("text" to "NO"),
                        "revision" to ("integer" to "NO"),
                        "created_at" to ("timestamp without time zone" to "NO"),
                    ),
                )
                val deleteRule = c.createStatement().executeQuery(
                    "SELECT rc.delete_rule FROM information_schema.referential_constraints rc " +
                        "JOIN information_schema.table_constraints tc ON tc.constraint_name = rc.constraint_name " +
                        "WHERE tc.table_name = 'user_avatar'",
                ).use { rs -> rs.next(); rs.getString(1) }
                assertThat(deleteRule).isEqualTo("CASCADE")

                lb.rollback(1, "")
                assertThat(c.tables()).doesNotContain("user_avatar")
                assertThat(c.tables()).contains("user_profile")
                assertThat(c.tables()).contains("usage_statistics_consent")

                lb.update(Contexts())
                assertThat(c.tables()).contains("user_avatar")
                assertThat(lb.listUnrunChangeSets(Contexts(), null).isEmpty()).isTrue()
            }
        } finally {
            postgres.stop()
        }
    }
}
