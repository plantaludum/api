package org.plantaludum.base.observation.adapter.out.persistence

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

class UnknownLicenceMediaMigrationTest {
    @Test
    fun `the migration deletes the photos of unknown licence and keeps every observation and its id`() {
        PostgreSQLContainer("postgres:17-alpine").use { postgres ->
            postgres.start()
            fun connect() = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)
            fun migrate(labels: String?) = connect().use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/observation/db.changelog-observation.yaml", ClassLoaderResourceAccessor(), database)
                    .use { it.update(Contexts(), labels?.let(::LabelExpression) ?: LabelExpression()) }
            }
            fun execute(sql: String) = connect().use { connection -> connection.createStatement().use { it.executeUpdate(sql) } }
            fun rows(sql: String): List<String> = connect().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(sql).use { result -> buildList { while (result.next()) add(result.getString(1)) } }
                }
            }

            migrate("!unknown-licence-media")
            execute("INSERT INTO observation (id, taxon_id, gbif_id, event_date) VALUES (101, 'ONLY', 1, '2026-01-01'), (102, 'MIXED', 2, '2026-01-01')")
            execute(
                """
                INSERT INTO observation_media (observation_id, type, url, license_type) VALUES
                  (101, 'STILL_IMAGE', 'https://example.test/only-unknown.jpg', 'UNKNOWN'),
                  (102, 'STILL_IMAGE', 'https://example.test/mixed-unknown.jpg', 'UNKNOWN'),
                  (102, 'STILL_IMAGE', 'https://example.test/mixed-open.jpg', 'CC_BY')
                """.trimIndent(),
            )

            migrate(null)

            assertThat(rows("SELECT id || ':' || taxon_id FROM observation ORDER BY id")).isEqualTo(listOf("101:ONLY", "102:MIXED"))
            assertThat(rows("SELECT observation_id || ':' || url FROM observation_media ORDER BY url"))
                .isEqualTo(listOf("102:https://example.test/mixed-open.jpg"))
        }
    }
}
