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

class TaxonObservationsEnrichmentMigrationTest {
    @Test
    fun `upgrade and rollback preserve existing observations and media`() {
        PostgreSQLContainer("postgres:17-alpine").use { postgres ->
            postgres.start()
            fun connect() = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)
            fun migrate(action: (Liquibase) -> Unit) = connect().use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/observation/db.changelog-observation.yaml", ClassLoaderResourceAccessor(), database)
                    .use(action)
            }
            fun value(sql: String): String? = connect().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(sql).use { rows -> check(rows.next()); rows.getString(1) }
                }
            }

            migrate { it.update(Contexts(), LabelExpression("!taxon-observations-enrichment")) }
            connect().use { connection ->
                connection.createStatement().use {
                    it.executeUpdate("INSERT INTO observation (taxon_id, gbif_id, event_date) VALUES ('ABC', 42, '2026-01-01')")
                    it.executeUpdate(
                        """
                        INSERT INTO observation_media (observation_id, type, url, license_type)
                        SELECT id, 'STILL_IMAGE', 'https://example.test/a.jpg', 'UNKNOWN' FROM observation WHERE gbif_id = 42
                        """.trimIndent(),
                    )
                }
            }

            val newTables = listOf("taxon_observations_enrichment_request", "species_enrichment", "gbif_batch", "gbif_batch_species", "observation_media_permanent_denial")
            migrate { it.update(Contexts()) }
            newTables.forEach { table ->
                assertThat(value("SELECT to_regclass('$table')::text")).isEqualTo(table)
                assertThat(value("SELECT count(*) FROM $table")).isEqualTo("0")
            }

            connect().use { connection ->
                connection.createStatement().use {
                    it.executeUpdate("INSERT INTO taxon_observations_enrichment_request(trigger_type, source_id) VALUES ('QUIZ_CREATED', 'q1')")
                    it.executeUpdate("INSERT INTO gbif_batch(id,species_ids,filter_sha256,observation_threshold,observation_target,account_slot,state) VALUES ('11111111-1111-1111-1111-111111111111',ARRAY['S1'],repeat('a',64),100,1000,'a','SUBMITTING')")
                    it.executeUpdate("INSERT INTO species_enrichment(species_id,batch_id) VALUES ('S1','11111111-1111-1111-1111-111111111111')")
                    it.executeUpdate("INSERT INTO gbif_batch_species(batch_id,species_id,initial_observations) VALUES ('11111111-1111-1111-1111-111111111111','S1',3)")
                    it.executeUpdate("INSERT INTO observation_media_permanent_denial(gbif_id,url) VALUES (42,'https://example.test/a.jpg')")
                }
            }
            assertThat(value("SELECT data_type FROM information_schema.columns WHERE table_name = 'observation' AND column_name = 'dataset_id'"))
                .isEqualTo("integer")
            migrate { it.rollback(2, Contexts(), LabelExpression("taxon-observations-enrichment")) }
            assertThat(value("SELECT data_type FROM information_schema.columns WHERE table_name = 'observation' AND column_name = 'dataset_id'"))
                .isEqualTo("smallint")
            newTables.forEach { table -> assertThat(value("SELECT to_regclass('$table')::text")).isEqualTo(null) }
            assertThat(value("SELECT taxon_id FROM observation WHERE gbif_id = 42")).isEqualTo("ABC")
            assertThat(value("SELECT url FROM observation_media")).isEqualTo("https://example.test/a.jpg")
        }
    }
}
