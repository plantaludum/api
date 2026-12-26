package org.plantaludum.base.quiz.adapter.out.persistence

import assertk.assertThat
import assertk.assertions.isEqualTo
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
import java.sql.Timestamp
import java.time.LocalDateTime
import java.util.UUID

/**
 * Verifies `quiz-6-editorial-quiz-type` against a real database.
 *
 * Deliberately has its own Testcontainers instance instead of sharing
 * `QuizPersistenceAdapterArrowContractTest`'s: that suite truncates `quiz` before every test and has
 * already applied the whole module changelog, which makes a targeted rollback meaningless.
 *
 * The rollback is applied to the **module-local** changelog only. Never roll back the master
 * changelog: `user` and `seeder` changesets run after `quiz` there. `quiz-7` and `quiz-8` follow
 * `quiz-6` in this changelog, so the test rolls them back too and re-applies everything but them,
 * because `quiz-7` purges the quizzes the test inserts. The later changeSets carry a label and are
 * left out of every run here, so that the rollback counts keep pointing at `quiz-6` to `quiz-8`.
 */
class QuizEditorialMigrationTest {

    companion object {
        // Eager start, same rationale as docs/testcontainers.md: nothing here boots a Spring context,
        // but starting at class-init keeps the container lifecycle unambiguous.
        private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }

        private const val CHANGELOG = "db/changelog/quiz/db.changelog-quiz.yaml"
        private const val EDITORIAL_AUTHOR = "438bc830-df5e-3c75-baad-be64b1f08d1e"
    }

    private fun connect(): Connection =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)

    /**
     * Each Liquibase instance owns (and closes) its own connection: reusing one JDBC connection after
     * `Liquibase.close()` would hand the next instance an already-closed connection.
     */
    private fun migrate(block: (Liquibase) -> Unit) {
        connect().use { connection ->
            val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
            Liquibase(CHANGELOG, ClassLoaderResourceAccessor(), database).use(block)
        }
    }

    /**
     * Applies the pending changeSets except the Catalogue of Life purge (`quiz-7`, `quiz-8`, labelled
     * `ref01-purge`), which would delete the quizzes the test has just inserted.
     */
    private fun applyAllButThePurge() = migrate { it.update(Contexts(), LabelExpression("!ref01-purge and !taxon-observations-enrichment and !games-without-score and !quiz-language and !quiz-species-changed-at")) }

    private fun rollBack(count: Int) = migrate { it.rollback(count, Contexts(), LabelExpression()) }

    private fun insertQuiz(connection: Connection, id: String, visibility: String, author: String) {
        connection.prepareStatement(
            "INSERT INTO quiz (id, name, type, visibility, author, assigned_to, created_at, updated_at) " +
                "VALUES (?, ?, 'USER_REGISTERED', ?, ?, NULL, ?, ?)",
        ).use { statement ->
            val now = Timestamp.valueOf(LocalDateTime.now())
            statement.setString(1, id)
            statement.setString(2, "Quiz $id")
            statement.setString(3, visibility)
            statement.setString(4, author)
            statement.setTimestamp(5, now)
            statement.setTimestamp(6, now)
            statement.executeUpdate()
        }
    }

    private fun typeOf(connection: Connection, id: String): String =
        connection.prepareStatement("SELECT type FROM quiz WHERE id = ?").use { statement ->
            statement.setString(1, id)
            statement.executeQuery().use { rows ->
                require(rows.next()) { "quiz $id not found" }
                rows.getString(1)
            }
        }

    @Test
    fun `quiz-6 backfills only the editorial author's GLOBAL quizzes, re-runs as a no-op and rolls back`() {
        // Apply the whole schema once, then remove just quiz-6 to simulate a pre-migration base.
        migrate { it.update(Contexts(), LabelExpression("!taxon-observations-enrichment and !games-without-score and !quiz-language and !quiz-species-changed-at")) }
        rollBack(3)

        val editorialGlobal = UUID.randomUUID().toString()
        val editorialFriend = UUID.randomUUID().toString()
        val communityGlobal = UUID.randomUUID().toString()

        connect().use { connection ->
            insertQuiz(connection, editorialGlobal, "GLOBAL", EDITORIAL_AUTHOR)
            // Same author but not GLOBAL: the backfill must leave it alone.
            insertQuiz(connection, editorialFriend, "FRIEND", EDITORIAL_AUTHOR)
            insertQuiz(connection, communityGlobal, "GLOBAL", "user-community-1")
        }

        applyAllButThePurge()

        connect().use { connection ->
            assertThat(typeOf(connection, editorialGlobal)).isEqualTo("EDITORIAL")
            assertThat(typeOf(connection, editorialFriend)).isEqualTo("USER_REGISTERED")
            assertThat(typeOf(connection, communityGlobal)).isEqualTo("USER_REGISTERED")

            // Idempotent: Liquibase never replays an applied changeset, so run its SQL by hand.
            // The predicate only matches USER_REGISTERED rows, hence zero rows once applied.
            val reRunCount = connection.prepareStatement(
                "UPDATE quiz SET type = 'EDITORIAL' " +
                    "WHERE type = 'USER_REGISTERED' AND author = ? AND visibility = 'GLOBAL'",
            ).use { statement ->
                statement.setString(1, EDITORIAL_AUTHOR)
                statement.executeUpdate()
            }
            assertThat(reRunCount).isEqualTo(0)
        }

        rollBack(1)

        connect().use { connection ->
            assertThat(typeOf(connection, editorialGlobal)).isEqualTo("USER_REGISTERED")
            assertThat(typeOf(connection, editorialFriend)).isEqualTo("USER_REGISTERED")
            assertThat(typeOf(connection, communityGlobal)).isEqualTo("USER_REGISTERED")
        }
    }

    private fun columnType(connection: Connection, table: String, column: String): String =
        connection.prepareStatement("SELECT data_type FROM information_schema.columns WHERE table_name = ? AND column_name = ?").use { statement ->
            statement.setString(1, table)
            statement.setString(2, column)
            statement.executeQuery().use { rows ->
                require(rows.next()) { "$table.$column not found" }
                rows.getString(1)
            }
        }

    @Test
    fun `quiz-7 purges the quiz data and types the taxon ids as strings, and rolls back`() {
        migrate { it.update(Contexts(), LabelExpression("!taxon-observations-enrichment and !games-without-score and !quiz-language and !quiz-species-changed-at")) }
        rollBack(2)

        val quiz = UUID.randomUUID().toString()
        connect().use { connection ->
            insertQuiz(connection, quiz, "GLOBAL", "user-community-2")
            connection.prepareStatement("INSERT INTO quiz_species (quiz_id, taxon_id) VALUES (?, 5386231)").use {
                it.setString(1, quiz)
                it.executeUpdate()
            }
        }

        migrate { it.update(Contexts(), LabelExpression("!taxon-observations-enrichment and !games-without-score and !quiz-language and !quiz-species-changed-at")) }

        connect().use { connection ->
            assertThat(columnType(connection, "quiz_species", "taxon_id")).isEqualTo("character varying")
            assertThat(columnType(connection, "quiz_game_error", "correct_taxon_id")).isEqualTo("character varying")
            assertThat(columnType(connection, "quiz_game_error", "answered_taxon_id")).isEqualTo("character varying")
            val remaining = connection.prepareStatement("SELECT count(*) FROM quiz").use { s -> s.executeQuery().use { it.next(); it.getInt(1) } }
            assertThat(remaining).isEqualTo(0)
        }

        rollBack(2)

        connect().use { connection ->
            assertThat(columnType(connection, "quiz_species", "taxon_id")).isEqualTo("bigint")
            assertThat(columnType(connection, "quiz_game_error", "correct_taxon_id")).isEqualTo("bigint")
        }

        migrate { it.update(Contexts(), LabelExpression("!taxon-observations-enrichment and !games-without-score and !quiz-language and !quiz-species-changed-at")) }
    }
}
