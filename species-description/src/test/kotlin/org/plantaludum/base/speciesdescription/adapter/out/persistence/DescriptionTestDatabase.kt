package org.plantaludum.base.speciesdescription.adapter.out.persistence

import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import javax.sql.DataSource

/** One migrated PostgreSQL for the persistence tests of the module, started with the first of them. */
internal object DescriptionTestDatabase {
    private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }

    init {
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
            Liquibase("db/changelog/species-description/db.changelog-species-description.yaml", ClassLoaderResourceAccessor(), database)
                .update(Contexts())
        }
    }

    /** Each call opens connections of its own. */
    fun newDataSource(): DataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)

    val dataSource: DataSource = newDataSource()
    val jdbc = NamedParameterJdbcTemplate(dataSource)

    fun schemaStore(source: DataSource = dataSource) =
        DescriptionSchemaStoreAdapter(NamedParameterJdbcTemplate(source), DataSourceTransactionManager(source))

    fun valueStore() = DescriptionValueStoreAdapter(jdbc)

    fun bulkLoader() = DescriptionBulkLoader(dataSource)

    fun clean() {
        jdbc.update(
            "TRUNCATE description_schema, description_node, description_option, description_label, " +
                "taxon_description_value, description_source, taxon_description_value_source RESTART IDENTITY CASCADE",
            emptyMap<String, Any>(),
        )
    }

    fun count(table: String, where: String = "true"): Long =
        jdbc.queryForObject("SELECT count(*) FROM $table WHERE $where", emptyMap<String, Any>(), Long::class.java)!!

    /** Stores a value as an earlier import would have, without any check against a schema. */
    fun storeValue(taxonId: String, path: String, fieldPath: String, json: String, verified: Boolean = false) {
        jdbc.update(
            "INSERT INTO taxon_description_value (taxon_id, path, field_path, value, verified, origin, updated_at) " +
                "VALUES (:taxonId, :path, :fieldPath, :json::jsonb, :verified, 'BOTASCOPIA', now())",
            mapOf("taxonId" to taxonId, "path" to path, "fieldPath" to fieldPath, "json" to json, "verified" to verified),
        )
    }
}
