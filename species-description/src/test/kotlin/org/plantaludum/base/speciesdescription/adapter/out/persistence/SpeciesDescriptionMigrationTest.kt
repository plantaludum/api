package org.plantaludum.base.speciesdescription.adapter.out.persistence

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsAll
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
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

/** Uses its own container because the one of the adapter tests is already migrated. */
class SpeciesDescriptionMigrationTest {

    private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
    private val changelog = "db/changelog/species-description/db.changelog-species-description.yaml"
    private val tables = listOf(
        "description_schema", "description_node", "description_option", "description_label",
        "taxon_description_value", "description_source", "taxon_description_value_source",
    )

    private fun Connection.tables(): Set<String> =
        createStatement().executeQuery(
            "SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename NOT LIKE 'databasechangelog%'",
        ).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toSet() }

    private fun Connection.functions(): Set<String> =
        createStatement().executeQuery(
            "SELECT proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname = 'public'",
        ).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toSet() }

    // On a connection of its own: Liquibase turns auto-commit off on its connection, where a
    // refused statement would abort the transaction of the migration.
    private fun <T> sql(statement: String, read: (java.sql.ResultSet) -> T): T =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { c ->
            c.createStatement().use { s -> s.executeQuery(statement).use { rs -> rs.next(); read(rs) } }
        }

    private fun run(statement: String) {
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { c ->
            c.createStatement().use { it.executeUpdate(statement) }
        }
    }

    private fun schema(commit: String, current: Boolean): Long = sql(
        "INSERT INTO description_schema (source_repository, source_ref, source_commit, source_committed_at, loaded_at, current) " +
            "VALUES ('repo', 'main', '$commit', now(), now(), $current) RETURNING id",
    ) { it.getLong(1) }

    @Test
    fun `migrates, rolls back and migrates again`() {
        try {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { c ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(c))
                val lb = Liquibase(changelog, ClassLoaderResourceAccessor(), database)

                lb.update(Contexts())
                assertThat(c.tables()).containsAll(*tables.toTypedArray())

                // One current schema, any number of earlier ones, one row per commit.
                val first = schema("a".repeat(40), current = true)
                schema("b".repeat(40), current = false)
                assertFailure { schema("c".repeat(40), current = true) }
                assertFailure { schema("a".repeat(40), current = false) }

                run("INSERT INTO description_node (schema_id, path, position, key, type) VALUES ($first, 'm', 0, 'm', 'GROUP')")
                run("INSERT INTO description_node (schema_id, path, parent_path, position, key, type, kind) VALUES ($first, 'm.f', 'm', 0, 'f', 'FIELD', 'TEXT')")
                assertFailure { run("INSERT INTO description_node (schema_id, path, position, key, type) VALUES ($first, 'm.g', 1, 'g', 'FIELD')") }
                assertFailure { run("INSERT INTO description_node (schema_id, path, position, key, type, kind) VALUES ($first, 'm.h', 1, 'h', 'GROUP', 'TEXT')") }
                assertFailure { run("INSERT INTO description_node (schema_id, path, position, key, type) VALUES ($first, 'm', 1, 'm', 'GROUP')") }
                run("INSERT INTO description_option (schema_id, field_path, key, position) VALUES ($first, 'm.f', 'yes', 0)")
                assertFailure { run("INSERT INTO description_option (schema_id, field_path, key, position) VALUES ($first, 'm.f', 'yes', 1)") }
                assertFailure { run("INSERT INTO description_option (schema_id, field_path, key, position) VALUES ($first, 'm.none', 'yes', 0)") }

                // One text per position, kind and language; an option of a node is another position.
                run("INSERT INTO description_label (path, kind, language, text, origin) VALUES ('m.f', 'LABEL', 'fra', 'Champ', 'BOTASCOPIA')")
                run("INSERT INTO description_label (path, option_key, kind, language, text, origin) VALUES ('m.f', 'yes', 'LABEL', 'fra', 'oui', 'BOTASCOPIA')")
                run("INSERT INTO description_label (path, kind, language, text, origin) VALUES ('m.f', 'LABEL', 'eng', 'Field', 'PLANTALUDUM')")
                assertFailure { run("INSERT INTO description_label (path, kind, language, text, origin) VALUES ('m.f', 'LABEL', 'fra', 'Autre', 'PLANTALUDUM')") }
                assertFailure { run("INSERT INTO description_label (path, kind, language, text, origin) VALUES ('m.f', 'HELP', 'fra', 'Aide', 'ELSEWHERE')") }

                // A changed text gets a later updated_at whatever the statement sets.
                val before = sql("SELECT updated_at FROM description_label WHERE path = 'm.f' AND option_key = '' AND language = 'fra'") { it.getTimestamp(1) }
                run("UPDATE description_label SET text = 'Champ modifié', updated_at = '2000-01-01' WHERE path = 'm.f' AND option_key = '' AND language = 'fra'")
                val after = sql("SELECT updated_at FROM description_label WHERE path = 'm.f' AND option_key = '' AND language = 'fra'") { it.getTimestamp(1) }
                assertThat(after).isGreaterThan(before)

                // One value per taxon and path; a source is stored once and linked in order.
                run("INSERT INTO taxon_description_value (taxon_id, path, field_path, value, verified, origin, updated_at) VALUES ('T1', 'm.f', 'm.f', '{\"text\": \"a\"}', false, 'BOTASCOPIA', now())")
                assertFailure { run("INSERT INTO taxon_description_value (taxon_id, path, field_path, value, verified, origin, updated_at) VALUES ('T1', 'm.f', 'm.f', '{\"text\": \"b\"}', true, 'BOTASCOPIA', now())") }
                run("INSERT INTO description_source (kind, reference) VALUES ('ISBN', '9782410013184'), ('URL', '9782410013184')")
                assertFailure { run("INSERT INTO description_source (kind, reference) VALUES ('ISBN', '9782410013184')") }
                assertFailure { run("INSERT INTO description_source (kind, reference) VALUES ('BOOK', 'x')") }
                run("INSERT INTO description_source (kind, reference) VALUES ('REFERENCE', repeat('long reference ', 1000))")
                run("INSERT INTO taxon_description_value_source (value_id, position, source_id) SELECT v.id, 0, s.id FROM taxon_description_value v, description_source s WHERE s.kind = 'ISBN'")

                // An earlier version goes with its nodes and options; values and texts stay.
                run("DELETE FROM description_schema WHERE id = $first")
                assertThat(sql("SELECT count(*) FROM description_node") { it.getInt(1) }).isEqualTo(0)
                assertThat(sql("SELECT count(*) FROM description_option") { it.getInt(1) }).isEqualTo(0)
                assertThat(sql("SELECT count(*) FROM taxon_description_value") { it.getInt(1) }).isEqualTo(1)
                assertThat(sql("SELECT count(*) FROM description_label") { it.getInt(1) }).isEqualTo(3)

                lb.rollback(1, "")
                assertThat(c.tables().intersect(tables.toSet())).isEmpty()
                assertThat(c.functions().contains("description_label_touch")).isEqualTo(false)

                lb.update(Contexts())
                assertThat(c.tables()).containsAll(*tables.toTypedArray())
                assertThat(lb.listUnrunChangeSets(Contexts(), null).isEmpty()).isTrue()
            }
        } finally {
            postgres.stop()
        }
    }
}
