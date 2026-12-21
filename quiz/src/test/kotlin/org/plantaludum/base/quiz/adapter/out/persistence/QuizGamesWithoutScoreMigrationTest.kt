package org.plantaludum.base.quiz.adapter.out.persistence

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import liquibase.Contexts
import liquibase.LabelExpression
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.Test
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager

/**
 * Verifies `quiz-10-games-without-score` on its own container: it needs a database stopped just
 * before the changeSet, which the suites sharing a fully migrated database cannot give.
 */
class QuizGamesWithoutScoreMigrationTest {

    @Test
    fun `update empties the three tables and changes their columns, and rollback restores the old ones`() {
        PostgreSQLContainer("postgres:17-alpine").use { postgres ->
            postgres.start()
            fun connect() = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)
            fun migrate(action: (Liquibase) -> Unit) = connect().use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/quiz/db.changelog-quiz.yaml", ClassLoaderResourceAccessor(), database).use(action)
            }
            fun value(sql: String): String? = connect().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(sql).use { rows -> if (rows.next()) rows.getString(1) else null }
                }
            }
            fun columnType(table: String, column: String): String? = value(
                "SELECT data_type FROM information_schema.columns WHERE table_name = '$table' AND column_name = '$column'",
            )
            fun nullable(table: String, column: String): String? = value(
                "SELECT is_nullable FROM information_schema.columns WHERE table_name = '$table' AND column_name = '$column'",
            )
            fun rowCounts() = listOf("quiz_game", "quiz_game_error", "quiz_progression").map { value("SELECT count(*) FROM $it") }

            migrate { it.update(Contexts(), LabelExpression("!games-without-score")) }
            connect().use { connection ->
                connection.createStatement().use {
                    it.executeUpdate(
                        """
                        INSERT INTO quiz_game (id, user_id, quiz_id, status, score, duration_seconds, started_at, finished_at)
                        VALUES ('old-game', 'player', 'quiz', 'COMPLETED', 80, 120, now(), now());
                        INSERT INTO quiz_game_error (game_id, correct_taxon_id, answered_taxon_id)
                        VALUES ('old-game', '3W7ZK', '6Z5L7');
                        INSERT INTO quiz_progression (id, user_id, quiz_id, best_score, times_played, last_played_at)
                        VALUES ('old-progression', 'player', 'quiz', 80, 1, now());
                        """.trimIndent(),
                    )
                }
            }
            assertThat(rowCounts()).isEqualTo(listOf("1", "1", "1"))

            migrate { it.update(Contexts()) }

            assertThat(rowCounts()).isEqualTo(listOf("0", "0", "0"))
            assertThat(columnType("quiz_game", "score")).isNull()
            assertThat(columnType("quiz_progression", "best_score")).isNull()
            listOf("level", "names").forEach { assertThat(columnType("quiz_game", it)).isEqualTo("character varying") }
            listOf("plant_count", "photos_per_question", "time_limit_seconds", "question_count", "right_answer_count").forEach {
                assertThat(columnType("quiz_game", it)).isEqualTo("integer")
            }
            assertThat(nullable("quiz_game", "time_limit_seconds")).isEqualTo("YES")
            assertThat(nullable("quiz_game", "question_count")).isEqualTo("NO")
            listOf("started_at", "finished_at").forEach {
                assertThat(columnType("quiz_game", it)).isEqualTo("timestamp with time zone")
            }
            assertThat(columnType("quiz_progression", "last_played_at")).isEqualTo("timestamp with time zone")
            assertThat(columnType("quiz_game_error", "reason")).isEqualTo("character varying")
            assertThat(columnType("quiz_game_error", "position")).isEqualTo("integer")
            assertThat(nullable("quiz_game_error", "answered_taxon_id")).isEqualTo("YES")
            assertThat(value("SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_quiz_game_history'"))
                .isEqualTo("CREATE INDEX idx_quiz_game_history ON public.quiz_game USING btree (user_id, finished_at DESC, id)")

            connect().use { connection ->
                connection.createStatement().use {
                    it.executeUpdate(
                        """
                        INSERT INTO quiz_game (id, user_id, quiz_id, status, level, plant_count, photos_per_question, names,
                          question_count, right_answer_count, duration_seconds, started_at, finished_at)
                        VALUES ('new-game', 'player', 'quiz', 'COMPLETED', 'EXPERT', 4, 1, 'SCIENTIFIC', 8, 8, 120, now(), now());
                        """.trimIndent(),
                    )
                }
            }

            migrate { it.rollback(1, Contexts(), LabelExpression("games-without-score")) }

            assertThat(rowCounts()).isEqualTo(listOf("0", "0", "0"))
            assertThat(columnType("quiz_game", "score")).isEqualTo("bigint")
            assertThat(columnType("quiz_game", "level")).isNull()
            assertThat(columnType("quiz_game", "question_count")).isNull()
            assertThat(columnType("quiz_game", "started_at")).isEqualTo("timestamp without time zone")
            assertThat(columnType("quiz_progression", "best_score")).isEqualTo("bigint")
            assertThat(columnType("quiz_progression", "last_played_at")).isEqualTo("timestamp without time zone")
            assertThat(columnType("quiz_game_error", "reason")).isNull()
            assertThat(columnType("quiz_game_error", "position")).isNull()
            assertThat(nullable("quiz_game_error", "answered_taxon_id")).isEqualTo("NO")
            assertThat(value("SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_quiz_game_history'")).isNull()

            migrate { it.update(Contexts()) }
            assertThat(columnType("quiz_game", "question_count")).isEqualTo("integer")
        }
    }
}
