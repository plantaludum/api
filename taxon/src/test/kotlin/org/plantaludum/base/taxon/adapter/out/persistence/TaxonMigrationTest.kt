package org.plantaludum.base.taxon.adapter.out.persistence

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsAll
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import liquibase.Contexts
import liquibase.LabelExpression
import liquibase.Liquibase
import liquibase.Scope
import liquibase.changelog.FastCheckService
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.Test
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager

/**
 * Verifies `taxon-4` to `taxon-9`, up and down, against a real PostgreSQL 17. `taxon-4` changes
 * the type of both sides of `fk_taxon_vernacular_name_taxon`, which PostgreSQL only accepts once
 * the constraint is dropped: a first `update` that passes is the proof that the changeSet drops
 * and recreates it.
 *
 * It has its own container because the adapter test shares a migrated schema. Rollbacks apply to
 * the module changelog only.
 */
class TaxonMigrationTest {

    companion object {
        private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
        private const val CHANGELOG = "db/changelog/taxon/db.changelog-taxon.yaml"
        /** `taxon-4` to the last changeSet: what a rollback to the schema of the GBIF keys undoes. */
        private const val SINCE_REF01_CHANGESETS = 6
        private const val SEARCH_009_CHANGESETS = 2
    }

    private fun connect(): Connection = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)

    private fun migrate(block: (Liquibase) -> Unit) {
        connect().use { connection ->
            val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
            // Liquibase remembers per JVM that a database is up to date, and a rollback does not
            // reset that, so a later update would run nothing. Each command of a real run is its
            // own process.
            Scope.getCurrentScope().getSingleton(FastCheckService::class.java).clearCache()
            Liquibase(CHANGELOG, ClassLoaderResourceAccessor(), database).use(block)
        }
    }

    private fun query(sql: String, vararg args: String): List<String> = connect().use { connection ->
        connection.prepareStatement(sql).use { statement ->
            args.forEachIndexed { index, arg -> statement.setString(index + 1, arg) }
            statement.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        }
    }

    private fun columns(table: String) =
        query("SELECT column_name FROM information_schema.columns WHERE table_name = ?", table).toSet()

    private fun columnType(table: String, column: String) =
        query("SELECT data_type FROM information_schema.columns WHERE table_name = ? AND column_name = ?", table, column).single()

    private fun constraints(table: String) =
        query("SELECT conname FROM pg_constraint WHERE conrelid = ?::regclass", table).toSet()

    private fun primaryKeyColumns(table: String) = query(
        """
        SELECT a.attname FROM pg_index i
        JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey)
        WHERE i.indrelid = ?::regclass AND i.indisprimary ORDER BY a.attname
        """.trimIndent(),
        table,
    )

    private fun indexes(table: String) = query("SELECT indexname FROM pg_indexes WHERE tablename = ?", table).toSet()

    private fun tableExists(table: String) = columns(table).isNotEmpty()

    @Test
    fun `taxon-4 to taxon-9 apply, roll back and apply again`() {
        migrate { it.update(Contexts()) }

        assertThat(columnType("taxon", "id")).isEqualTo("character varying")
        assertThat(columnType("taxon_vernacular_name", "taxon_id")).isEqualTo("character varying")
        assertThat(constraints("taxon_vernacular_name")).containsAll("fk_taxon_vernacular_name_taxon", "pk_taxon_vernacular_name")
        assertThat(constraints("taxon")).containsAll("fk_taxon_parent")
        assertThat(primaryKeyColumns("taxon_vernacular_name")).isEqualTo(listOf("language", "name", "taxon_id"))
        assertThat(tableExists("taxon_ancestor")).isFalse()
        assertThat(columns("taxon")).containsAll(
            "rank", "status", "parent_id", "kingdom", "phylum", "clazz", "order", "family", "genus", "search_name",
        )
        listOf("gbif_nub_key", "gbif_parent_key", "gbif_accepted_key", "vernacular_lookup_at", "vernacular_lookup_outcome").forEach {
            assertThat(columns("taxon")).doesNotContain(it)
        }
        assertThat(columns("taxon_vernacular_name")).containsAll("search_name")
        assertThat(indexes("taxon")).containsAll("idx_taxon_search_name", "idx_taxon_parent_id")
        assertThat(indexes("taxon_vernacular_name")).containsAll(
            "uq_taxon_vernacular_name_preferred", "idx_taxon_vernacular_name_search_name",
        )

        migrate { it.rollback(SINCE_REF01_CHANGESETS, Contexts(), LabelExpression()) }

        assertThat(columnType("taxon", "id")).isEqualTo("bigint")
        assertThat(columnType("taxon_vernacular_name", "taxon_id")).isEqualTo("bigint")
        assertThat(tableExists("taxon_ancestor")).isTrue()
        assertThat(constraints("taxon_vernacular_name")).containsAll("fk_taxon_vernacular_name_taxon")
        assertThat(primaryKeyColumns("taxon_vernacular_name")).isEqualTo(listOf("language", "taxon_id"))
        assertThat(columns("taxon")).containsAll("gbif_nub_key", "vernacular_lookup_at", "vernacular_lookup_outcome")
        assertThat(columns("taxon")).doesNotContain("rank")
        assertThat(columns("taxon")).doesNotContain("search_name")

        migrate { it.update(Contexts()) }

        assertThat(columnType("taxon", "id")).isEqualTo("character varying")
        assertThat(tableExists("taxon_ancestor")).isFalse()
    }

    @Test
    fun `taxon-8 and taxon-9 add the word search and roll back to the French trigram index`() {
        migrate { it.update(Contexts()) }
        assertSearchSchema()

        migrate { it.rollback(SEARCH_009_CHANGESETS, Contexts(), LabelExpression()) }

        assertThat(columns("taxon")).doesNotContain("search_vector")
        assertThat(columns("taxon_vernacular_name")).doesNotContain("search_vector")
        assertThat(indexes("taxon")).doesNotContain("idx_taxon_search_vector")
        assertThat(indexes("taxon_vernacular_name")).containsAll("idx_taxon_vernacular_name_search_name_fra")
        assertThat(indexes("taxon_vernacular_name")).doesNotContain("idx_taxon_vernacular_name_search_name")
        assertThat(indexes("taxon_vernacular_name")).doesNotContain("idx_taxon_vernacular_name_search_vector")

        migrate { it.update(Contexts()) }
        assertSearchSchema()
    }

    private fun assertSearchSchema() {
        assertThat(columns("taxon")).containsAll("search_name", "search_vector")
        assertThat(columns("taxon_vernacular_name")).containsAll("search_name", "search_vector")
        assertThat(indexes("taxon")).containsAll("idx_taxon_search_name", "idx_taxon_search_vector")
        assertThat(indexes("taxon_vernacular_name")).containsAll(
            "idx_taxon_vernacular_name_search_name", "idx_taxon_vernacular_name_search_vector",
        )
        assertThat(indexes("taxon_vernacular_name")).doesNotContain("idx_taxon_vernacular_name_search_name_fra")
        assertThat(query("SELECT indexdef FROM pg_indexes WHERE indexname = ?", "idx_taxon_search_vector").single())
            .contains("species")
    }
}
