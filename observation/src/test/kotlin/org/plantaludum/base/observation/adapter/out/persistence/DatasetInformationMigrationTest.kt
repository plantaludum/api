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

class DatasetInformationMigrationTest {
    @Test
    fun `the migration adds the dataset information to the stored datasets, and its rollback keeps their keys`() {
        PostgreSQLContainer("postgres:17-alpine").use { postgres ->
            postgres.start()
            fun connect() = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)
            fun migrate(block: (Liquibase) -> Unit) = connect().use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/observation/db.changelog-observation.yaml", ClassLoaderResourceAccessor(), database).use(block)
            }
            fun execute(sql: String) = connect().use { connection -> connection.createStatement().use { it.executeUpdate(sql) } }
            fun rows(sql: String): List<String> = connect().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(sql).use { result -> buildList { while (result.next()) add(result.getString(1)) } }
                }
            }
            fun columns() = rows(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'gbif_observation_dataset' ORDER BY ordinal_position",
            )

            migrate { it.update(Contexts(), LabelExpression("!dataset-information")) }
            execute("INSERT INTO gbif_observation_dataset (dataset_key) VALUES ('50c9509d-22c7-4a22-a47d-8c48425ef4a7')")
            assertThat(columns()).isEqualTo(listOf("id", "dataset_key"))

            migrate { it.update(Contexts(), LabelExpression()) }

            assertThat(columns()).isEqualTo(
                listOf(
                    "id", "dataset_key", "title", "doi", "publisher_name", "license", "citation",
                    "metadata_read_at", "metadata_next_read_at", "has_displayable_photo",
                ),
            )
            assertThat(
                rows(
                    "SELECT dataset_key || ':' || (title IS NULL) || ':' || (metadata_next_read_at IS NULL) || ':' || has_displayable_photo " +
                        "FROM gbif_observation_dataset",
                ),
            ).isEqualTo(listOf("50c9509d-22c7-4a22-a47d-8c48425ef4a7:true:true:false"))

            migrate { it.rollback(1, Contexts(), LabelExpression()) }

            assertThat(columns()).isEqualTo(listOf("id", "dataset_key"))
            assertThat(rows("SELECT dataset_key FROM gbif_observation_dataset")).isEqualTo(listOf("50c9509d-22c7-4a22-a47d-8c48425ef4a7"))

            migrate { it.update(Contexts(), LabelExpression()) }

            assertThat(columns().size).isEqualTo(10)
        }
    }
}
