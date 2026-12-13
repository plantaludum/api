package org.plantaludum.base.observation.adapter.out.persistence

import assertk.assertThat
import assertk.assertions.containsAll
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
 * Verifies `observation-3` to `observation-6`, up and down, against a real database.
 *
 * It has its own container: the adapter contract test shares a migrated schema, which makes a
 * targeted rollback meaningless. Rollbacks apply to the module-local changelog only, because the
 * master changelog runs other modules' changeSets after these.
 */
class ObservationMigrationTest {

    companion object {
        private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
        private const val CHANGELOG = "db/changelog/observation/db.changelog-observation.yaml"
        private val SLIM_OBSERVATION = listOf(
            "identified_by", "date_identified", "remarks", "geodetic_datum", "coordinate_uncertainty_in_meters", "verification_status",
        )
        private val SLIM_MEDIA = listOf("format", "title", "source", "creator", "license_attribution_required", "license_source_url")
    }

    private fun connect(): Connection = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)

    private fun migrate(block: (Liquibase) -> Unit) {
        connect().use { connection ->
            val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
            Liquibase(CHANGELOG, ClassLoaderResourceAccessor(), database).use(block)
        }
    }

    private fun columns(table: String): Set<String> = connect().use { connection ->
        connection.prepareStatement("SELECT column_name FROM information_schema.columns WHERE table_name = ?").use { statement ->
            statement.setString(1, table)
            statement.executeQuery().use { rows -> buildSet { while (rows.next()) add(rows.getString(1)) } }
        }
    }

    private fun indexes(): Set<String> = connect().use { connection ->
        connection.prepareStatement("SELECT indexname FROM pg_indexes WHERE tablename IN ('observation', 'observation_media')").use { statement ->
            statement.executeQuery().use { rows -> buildSet { while (rows.next()) add(rows.getString(1)) } }
        }
    }

    private fun tableExists(table: String): Boolean = columns(table).isNotEmpty()

    private fun columnType(table: String, column: String): String = connect().use { connection ->
        connection.prepareStatement("SELECT data_type FROM information_schema.columns WHERE table_name = ? AND column_name = ?").use { statement ->
            statement.setString(1, table)
            statement.setString(2, column)
            statement.executeQuery().use { rows -> rows.next(); rows.getString(1) }
        }
    }

    @Test
    fun `observation-3 to observation-6 apply, roll back and apply again`() {
        migrate { it.update(Contexts()) }

        assertThat(columns("observation")).containsAll("event_time", "institution_code", "source_url", "locality", "country_code", "species_taxon_id")
        assertThat(columns("observation")).doesNotContain("country")
        assertThat(columnType("observation", "taxon_id")).isEqualTo("character varying")
        // The refresh state is keyed by the same taxon ids as the observations.
        assertThat(columnType("taxon_media_refresh", "taxon_id")).isEqualTo("character varying")
        assertThat(indexes()).containsAll(
            "idx_observation_taxon_id_id", "idx_observation_species_taxon_id_id", "idx_observation_media_observation_id",
        )
        assertThat(indexes()).doesNotContain("idx_observation_taxon_id")
        SLIM_OBSERVATION.forEach { assertThat(columns("observation")).doesNotContain(it) }
        SLIM_MEDIA.forEach { assertThat(columns("observation_media")).doesNotContain(it) }
        assertThat(columns("observation")).containsAll("recorded_by", "decimal_latitude", "decimal_longitude", "dataset_key")
        assertThat(columns("observation_media")).containsAll("created_date", "type", "url", "license_type", "license_rights_holder")

        migrate { it.rollback(1, Contexts(), LabelExpression()) }

        assertThat(columns("observation")).containsAll(*SLIM_OBSERVATION.toTypedArray())
        assertThat(columns("observation_media")).containsAll(*SLIM_MEDIA.toTypedArray())

        migrate { it.rollback(1, Contexts(), LabelExpression()) }

        assertThat(columnType("observation", "taxon_id")).isEqualTo("bigint")
        assertThat(columnType("taxon_media_refresh", "taxon_id")).isEqualTo("bigint")
        assertThat(columns("observation")).doesNotContain("species_taxon_id")
        assertThat(indexes()).containsAll("idx_observation_taxon_id")
        assertThat(indexes()).doesNotContain("idx_observation_taxon_id_id")

        migrate { it.rollback(2, Contexts(), LabelExpression()) }

        assertThat(columns("observation")).containsAll("country", "locality", "country_code")
        listOf("event_time", "institution_code", "source_url").forEach { column ->
            assertThat(columns("observation")).doesNotContain(column)
        }
        assertThat(indexes()).doesNotContain("idx_observation_taxon_id")
        assertThat(indexes()).doesNotContain("idx_observation_media_observation_id")
        assertThat(tableExists("taxon_media_refresh")).isTrue()

        migrate { it.update(Contexts()) }
        migrate { it.update(Contexts()) }

        assertThat(columns("observation")).doesNotContain("country")
        assertThat(columns("observation").containsAll(listOf("event_time", "institution_code", "source_url"))).isEqualTo(true)
    }
}
