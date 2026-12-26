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
import java.sql.DriverManager

class QuizSpeciesChangedAtMigrationTest {
    @Test
    fun `upgrade and rollback keep the existing quizzes and leave them without a species change`() {
        PostgreSQLContainer("postgres:17-alpine").use { postgres ->
            postgres.start()
            fun connect() = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)
            fun migrate(action: (Liquibase) -> Unit) = connect().use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/quiz/db.changelog-quiz.yaml", ClassLoaderResourceAccessor(), database).use(action)
            }
            fun value(sql: String): String? = connect().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(sql).use { rows -> check(rows.next()); rows.getString(1) }
                }
            }
            val changeColumns =
                "SELECT count(*) FROM information_schema.columns WHERE table_name = 'quiz' AND column_name = 'species_changed_at'"

            migrate { it.update(Contexts(), LabelExpression("!quiz-species-changed-at")) }
            assertThat(value(changeColumns)).isEqualTo("0")
            connect().use { connection ->
                connection.createStatement().use {
                    it.executeUpdate(
                        """
                        INSERT INTO quiz (id, name, type, visibility, author, created_at, updated_at)
                        VALUES ('existing', 'Existing quiz', 'USER_REGISTERED', 'GLOBAL', 'author', now(), now())
                        """.trimIndent(),
                    )
                }
            }

            migrate { it.update(Contexts()) }
            assertThat(value(changeColumns)).isEqualTo("1")
            assertThat(value("SELECT species_changed_at FROM quiz WHERE id = 'existing'")).isEqualTo(null)
            assertThat(value("SELECT is_nullable FROM information_schema.columns WHERE table_name = 'quiz' AND column_name = 'species_changed_at'"))
                .isEqualTo("YES")

            migrate { it.rollback(1, Contexts(), LabelExpression("quiz-species-changed-at")) }
            assertThat(value(changeColumns)).isEqualTo("0")
            assertThat(value("SELECT name FROM quiz WHERE id = 'existing'")).isEqualTo("Existing quiz")

            migrate { it.update(Contexts()) }
            assertThat(value(changeColumns)).isEqualTo("1")
        }
    }
}
