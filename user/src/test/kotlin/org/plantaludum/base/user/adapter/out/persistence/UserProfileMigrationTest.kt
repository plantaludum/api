package org.plantaludum.base.user.adapter.out.persistence

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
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
 * rollback runs on the **module-local** user changelog only, never on the master, where other
 * modules' changesets follow.
 */
class UserProfileMigrationTest {

    private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
    private val changelog = "db/changelog/user/db.changelog-user.yaml"

    // The changeSets after user-profile-4 are left out, so that rollback(4) still targets
    // user-profile-1..4.
    private val labels = LabelExpression("!usage-statistics-consent and !user-avatar")

    private fun <T> withLiquibase(block: (Liquibase, Connection) -> T): T =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
            block(Liquibase(changelog, ClassLoaderResourceAccessor(), database), connection)
        }

    private fun Connection.tables(): Set<String> =
        createStatement().executeQuery(
            "SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename NOT LIKE 'databasechangelog%'",
        ).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toSet() }

    private fun Connection.indexExists(name: String): Boolean =
        prepareStatement("SELECT 1 FROM pg_indexes WHERE indexname = ?").use { st ->
            st.setString(1, name); st.executeQuery().use { it.next() }
        }

    private fun Connection.columnExists(table: String, column: String): Boolean =
        prepareStatement("SELECT 1 FROM information_schema.columns WHERE table_name = ? AND column_name = ?").use { st ->
            st.setString(1, table); st.setString(2, column); st.executeQuery().use { it.next() }
        }

    @Test
    fun `migrates, rolls back the five changesets without cascade, and migrates again`() {
        try {
            withLiquibase { lb, c ->
                lb.update(Contexts(), labels)
                assertThat(c.tables()).contains("user_profile")
                assertThat(c.tables()).contains("user_profile_sync_state")
                assertThat(c.tables()).doesNotContain("quiz") // the quiz table is never touched here
                assertThat(c.indexExists("idx_user_profile_username_search")).isTrue()
                val generated = c.createStatement().executeQuery(
                    "SELECT is_generated FROM information_schema.columns " +
                        "WHERE table_name = 'user_profile' AND column_name = 'username_search'",
                ).use { rs -> rs.next(); rs.getString(1) }
                assertThat(generated).isEqualTo("ALWAYS")
                val rows = c.createStatement().executeQuery("SELECT count(*) FROM user_profile_sync_state WHERE id = 1")
                    .use { rs -> rs.next(); rs.getInt(1) }
                assertThat(rows).isEqualTo(1)

                val nullable = c.createStatement().executeQuery(
                    "SELECT is_nullable FROM information_schema.columns " +
                        "WHERE table_name = 'user_profile' AND column_name = 'registered_at'",
                ).use { rs -> rs.next(); rs.getString(1) }
                assertThat(nullable).isEqualTo("YES")

                lb.rollback(1, "")
                assertThat(c.columnExists("user_profile", "registered_at")).isFalse()
                assertThat(c.columnExists("user_profile", "created_at")).isTrue()

                lb.rollback(4, "")
                assertThat(c.tables()).isEqualTo(setOf("user_friendship", "user_block"))
                assertThat(c.indexExists("idx_user_profile_username_search")).isFalse()
                // user-profile-1's rollback is a documented no-op: the shared function stays (owned by quiz-4).
                val function = c.createStatement().executeQuery("SELECT count(*) FROM pg_proc WHERE proname = 'plantaludum_unaccent'")
                    .use { rs -> rs.next(); rs.getInt(1) }
                assertThat(function).isEqualTo(1)

                lb.update(Contexts(), labels)
                assertThat(c.tables()).contains("user_profile")
                assertThat(c.columnExists("user_profile", "registered_at")).isTrue()
                assertThat(lb.listUnrunChangeSets(Contexts(), labels).isEmpty()).isTrue()
            }
        } finally {
            postgres.stop()
        }
    }
}
