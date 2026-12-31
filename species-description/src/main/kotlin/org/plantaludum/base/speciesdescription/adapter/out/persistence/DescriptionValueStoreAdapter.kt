package org.plantaludum.base.speciesdescription.adapter.out.persistence

import arrow.core.Either
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionValueStorePort
import org.plantaludum.base.speciesdescription.application.port.out.StoredValue
import org.plantaludum.base.speciesdescription.application.port.out.StoredValueGroup
import org.plantaludum.base.speciesdescription.domain.DataPath
import org.plantaludum.base.speciesdescription.domain.DescriptionSource
import org.plantaludum.base.speciesdescription.domain.SchemaPath
import org.plantaludum.base.speciesdescription.domain.SourceKind
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate

internal class DescriptionValueStoreAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
) : DescriptionValueStorePort {

    override suspend fun valuesOf(taxonId: String): Either<DescriptionFailure, List<StoredValue>> =
        storage("Reading the description values") {
            val parameters = mapOf("taxonId" to taxonId)
            val sources = HashMap<Long, MutableList<DescriptionSource>>()
            jdbc.query(
                """
                SELECT l.value_id, s.kind, s.reference
                FROM taxon_description_value v
                JOIN taxon_description_value_source l ON l.value_id = v.id
                JOIN description_source s ON s.id = l.source_id
                WHERE v.taxon_id = :taxonId
                ORDER BY l.value_id, l.position
                """.trimIndent(),
                parameters,
            ) { row ->
                DescriptionSource.of(SourceKind.valueOf(row.getString("kind")), row.getString("reference"))
                    ?.let { sources.getOrPut(row.getLong("value_id")) { ArrayList() } += it }
            }
            jdbc.query(
                "SELECT id, path, value::text AS value, verified FROM taxon_description_value WHERE taxon_id = :taxonId",
                parameters,
            ) { row, _ ->
                val path = DataPath.of(row.getString("path"))
                val value = FieldValueJson.decode(row.getString("value"))
                if (path == null || value == null) null
                else StoredValue(path, value, row.getBoolean("verified"), sources[row.getLong("id")].orEmpty())
            }.filterNotNull()
        }

    override suspend fun valueGroups(): Either<DescriptionFailure, List<StoredValueGroup>> =
        storage("Reading the description values") {
            jdbc.query(
                "SELECT field_path, value::text AS value, count(*) AS values FROM taxon_description_value GROUP BY field_path, value",
                emptyMap<String, Any>(),
            ) { row, _ ->
                StoredValueGroup(SchemaPath(row.getString("field_path")), FieldValueJson.decode(row.getString("value")), row.getLong("values"))
            }
        }
}
