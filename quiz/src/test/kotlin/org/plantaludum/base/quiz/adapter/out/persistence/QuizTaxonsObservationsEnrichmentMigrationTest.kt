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

class QuizTaxonsObservationsEnrichmentMigrationTest {
    @Test
    fun `upgrade and rollback preserve existing quiz and leave no backfill`() {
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

            migrate { it.update(Contexts(), LabelExpression("!taxon-observations-enrichment")) }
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
            assertThat(value("SELECT to_regclass('quiz_taxons_observations_enrichment_outbox')::text")).isEqualTo("quiz_taxons_observations_enrichment_outbox")
            assertThat(value("SELECT count(*) FROM quiz_taxons_observations_enrichment_outbox")).isEqualTo("0")
            assertThat(value("SELECT name FROM quiz WHERE id = 'existing'")).isEqualTo("Existing quiz")

            migrate { it.rollback(2, Contexts(), LabelExpression("taxon-observations-enrichment")) }
            assertThat(value("SELECT to_regclass('quiz_taxons_observations_enrichment_outbox')::text")).isEqualTo(null)
            assertThat(value("SELECT name FROM quiz WHERE id = 'existing'")).isEqualTo("Existing quiz")
        }
    }

    @Test
    fun `an outbox keyed by request accepts several rows per quiz and rolls back to one row per quiz`() {
        PostgreSQLContainer("postgres:17-alpine").use { postgres ->
            postgres.start()
            fun connect() = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)
            fun migrate(action: (Liquibase) -> Unit) = connect().use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/quiz/db.changelog-quiz.yaml", ClassLoaderResourceAccessor(), database).use(action)
            }
            fun execute(sql: String) = connect().use { connection -> connection.createStatement().use { it.executeUpdate(sql) } }
            fun values(sql: String): List<String?> = connect().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
                }
            }
            val outbox = "quiz_taxons_observations_enrichment_outbox"
            val primaryKey = """
                SELECT a.attname FROM pg_index i JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey)
                WHERE i.indrelid = '$outbox'::regclass AND i.indisprimary
            """.trimIndent()

            migrate { it.update(Contexts(), LabelExpression("!quiz-edit-enrichment")) }
            assertThat(values(primaryKey)).isEqualTo(listOf<String?>("quiz_id"))
            execute("INSERT INTO $outbox (quiz_id, taxon_ids) VALUES ('waiting', '{A,B}')")

            migrate { it.update(Contexts()) }
            assertThat(values(primaryKey)).isEqualTo(listOf<String?>("id"))
            assertThat(values("SELECT trigger_type FROM $outbox WHERE quiz_id = 'waiting' AND source_id IS NULL"))
                .isEqualTo(listOf<String?>("QUIZ_CREATED"))

            execute("INSERT INTO $outbox (quiz_id, taxon_ids) VALUES ('created', '{A}')")
            execute(
                "INSERT INTO $outbox (quiz_id, taxon_ids, trigger_type, source_id) VALUES " +
                    "('created', '{C}', 'QUIZ_EDITED', 'created:1'), ('created', '{D}', 'QUIZ_EDITED', 'created:2')",
            )
            assertThat(values("SELECT count(*) FROM $outbox WHERE quiz_id = 'created'")).isEqualTo(listOf<String?>("3"))

            migrate { it.rollback(1, Contexts(), LabelExpression("quiz-edit-enrichment")) }
            assertThat(values(primaryKey)).isEqualTo(listOf<String?>("quiz_id"))
            assertThat(values("SELECT quiz_id || taxon_ids::text FROM $outbox ORDER BY quiz_id"))
                .isEqualTo(listOf<String?>("created{A}", "waiting{A,B}"))

            migrate { it.update(Contexts()) }
            assertThat(values(primaryKey)).isEqualTo(listOf<String?>("id"))
        }
    }
}
