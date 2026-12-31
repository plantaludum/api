package org.plantaludum.base.speciesdescription.adapter.out.persistence

import arrow.core.Either
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionSchemaStorePort
import org.plantaludum.base.speciesdescription.application.port.out.SchemaRevision
import org.plantaludum.base.speciesdescription.application.port.out.StoredSchema
import org.plantaludum.base.speciesdescription.domain.DescriptionSchema
import org.plantaludum.base.speciesdescription.domain.FieldDefinition
import org.plantaludum.base.speciesdescription.domain.FieldKind
import org.plantaludum.base.speciesdescription.domain.FieldOption
import org.plantaludum.base.speciesdescription.domain.LabelKind
import org.plantaludum.base.speciesdescription.domain.LabelPosition
import org.plantaludum.base.speciesdescription.domain.SchemaLabel
import org.plantaludum.base.speciesdescription.domain.SchemaLabels
import org.plantaludum.base.speciesdescription.domain.SchemaNode
import org.plantaludum.base.speciesdescription.domain.SchemaPath
import org.plantaludum.base.speciesdescription.domain.SchemaVersion
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * The schema versions and the texts. The structure of a version is rows of `description_node`
 * and `description_option`; the texts are in `description_label`, keyed by position and not by
 * version, so that a text outlives the version it was loaded with.
 */
internal class DescriptionSchemaStoreAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : DescriptionSchemaStorePort {

    private val write = TransactionTemplate(transactionManager)

    // One snapshot for the revision and the content, so that the content is the one of the
    // revision it is cached under.
    private val snapshot = TransactionTemplate(transactionManager).apply {
        isReadOnly = true
        isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
    }

    override suspend fun revision(): Either<DescriptionFailure, SchemaRevision> =
        storage("Reading the description schema revision") { readRevision() }

    override suspend fun current(): Either<DescriptionFailure, StoredSchema?> =
        storage("Reading the description schema") {
            snapshot.execute {
                val revision = readRevision()
                val schemaId = revision.schemaId ?: return@execute null
                StoredSchema(revision, readSchema(schemaId), readLabels())
            }
        }

    override suspend fun replaceCurrent(schema: DescriptionSchema, labels: List<SchemaLabel>): Either<DescriptionFailure, Unit> =
        storage("Storing the description schema") {
            write.executeWithoutResult {
                val schemaId = insertVersion(schema.version)
                insertNodes(schemaId, schema)
                replaceLabels(labels)
            }
        }

    private fun readRevision(): SchemaRevision =
        jdbc.queryForObject(
            """
            SELECT (SELECT id FROM description_schema WHERE current) AS schema_id,
                   (SELECT count(*) FROM description_label) AS label_count,
                   (SELECT max(updated_at) FROM description_label) AS labels_updated_at
            """.trimIndent(),
            NO_PARAMETERS,
        ) { row, _ ->
            SchemaRevision(
                schemaId = row.getLong("schema_id").takeUnless { row.wasNull() },
                labelCount = row.getLong("label_count"),
                labelsUpdatedAt = row.getObject("labels_updated_at", OffsetDateTime::class.java)?.toInstant(),
            )
        }!!

    private fun readSchema(schemaId: Long): DescriptionSchema {
        val parameters = mapOf("schemaId" to schemaId)
        val version = jdbc.queryForObject(
            "SELECT source_repository, source_ref, source_commit, source_committed_at FROM description_schema WHERE id = :schemaId",
            parameters,
        ) { row, _ ->
            SchemaVersion(
                repository = row.getString("source_repository"),
                ref = row.getString("source_ref"),
                commit = row.getString("source_commit"),
                committedAt = row.getObject("source_committed_at", OffsetDateTime::class.java).toInstant(),
            )
        }!!
        val options = HashMap<String, MutableList<FieldOption>>()
        jdbc.query(
            "SELECT field_path, key, default_weight FROM description_option WHERE schema_id = :schemaId ORDER BY field_path, position",
            parameters,
        ) { row ->
            options.getOrPut(row.getString("field_path")) { ArrayList() } +=
                FieldOption(row.getString("key"), row.getBigDecimal("default_weight"))
        }
        val rows = jdbc.query(
            """
            SELECT path, parent_path, key, type, opened_by, kind, unit, min_value, max_value, max_length, markdown, identifies_item
            FROM description_node WHERE schema_id = :schemaId ORDER BY position
            """.trimIndent(),
            parameters,
        ) { row, _ -> row.toNodeRow() }
        val byParent = rows.groupBy { it.parentPath }

        fun build(row: NodeRow): SchemaNode {
            val path = SchemaPath(row.path)
            val children = byParent[row.path].orEmpty().map(::build)
            return when (row.type) {
                GROUP -> SchemaNode.Group(path, row.key, row.openedBy, children)
                LIST -> SchemaNode.RepeatableList(path, row.key, row.openedBy, children)
                else -> SchemaNode.Field(path, row.key, row.openedBy, children, row.definition(options[row.path].orEmpty()), row.identifiesItem)
            }
        }
        return DescriptionSchema(version, byParent[null].orEmpty().map(::build))
    }

    private fun readLabels(): SchemaLabels =
        SchemaLabels(
            jdbc.query("SELECT path, option_key, kind, language, text FROM description_label", NO_PARAMETERS) { row, _ ->
                SchemaLabel(
                    position = LabelPosition(SchemaPath(row.getString("path")), row.getString("option_key").ifEmpty { null }),
                    kind = LabelKind.valueOf(row.getString("kind")),
                    language = row.getString("language"),
                    text = row.getString("text"),
                )
            },
        )

    // A version loaded earlier and replaced since is removed before it is loaded again, so that
    // its rows are the ones of the file read now.
    private fun insertVersion(version: SchemaVersion): Long {
        jdbc.update("UPDATE description_schema SET current = false WHERE current", NO_PARAMETERS)
        jdbc.update("DELETE FROM description_schema WHERE source_commit = :commit", mapOf("commit" to version.commit))
        return jdbc.queryForObject(
            """
            INSERT INTO description_schema (source_repository, source_ref, source_commit, source_committed_at, loaded_at, current)
            VALUES (:repository, :ref, :commit, :committedAt, now(), true)
            RETURNING id
            """.trimIndent(),
            mapOf(
                "repository" to version.repository,
                "ref" to version.ref,
                "commit" to version.commit,
                "committedAt" to version.committedAt.atOffset(ZoneOffset.UTC),
            ),
            Long::class.java,
        )!!
    }

    private fun insertNodes(schemaId: Long, schema: DescriptionSchema) {
        val nodes = ArrayList<MapSqlParameterSource>()
        val options = ArrayList<MapSqlParameterSource>()

        fun collect(node: SchemaNode, parent: SchemaNode?, position: Int) {
            val definition = (node as? SchemaNode.Field)?.definition
            val range = definition as? FieldDefinition.Range
            val text = definition as? FieldDefinition.Text
            nodes += MapSqlParameterSource()
                .addValue("schemaId", schemaId)
                .addValue("path", node.path.value)
                .addValue("parentPath", parent?.path?.value)
                .addValue("position", position)
                .addValue("key", node.key)
                .addValue("type", node.typeName())
                .addValue("openedBy", node.openedBy)
                .addValue("kind", definition?.kind?.name)
                .addValue("unit", range?.unit)
                .addValue("minValue", range?.min)
                .addValue("maxValue", range?.max)
                .addValue("maxLength", text?.maxLength)
                .addValue("markdown", text?.markdown ?: false)
                .addValue("identifiesItem", (node as? SchemaNode.Field)?.identifiesItem ?: false)
            (definition as? FieldDefinition.Choice)?.options?.forEachIndexed { index, option ->
                options += MapSqlParameterSource()
                    .addValue("schemaId", schemaId)
                    .addValue("fieldPath", node.path.value)
                    .addValue("key", option.key)
                    .addValue("position", index)
                    .addValue("defaultWeight", option.defaultWeight)
            }
            node.children.forEachIndexed { index, child -> collect(child, node, index) }
        }
        schema.sections.forEachIndexed { index, section -> collect(section, null, index) }

        jdbc.batchUpdate(
            """
            INSERT INTO description_node (schema_id, path, parent_path, position, key, type, opened_by, kind, unit,
                                          min_value, max_value, max_length, markdown, identifies_item)
            VALUES (:schemaId, :path, :parentPath, :position, :key, :type, :openedBy, :kind, :unit,
                    :minValue, :maxValue, :maxLength, :markdown, :identifiesItem)
            """.trimIndent(),
            nodes.toTypedArray(),
        )
        jdbc.batchUpdate(
            """
            INSERT INTO description_option (schema_id, field_path, key, position, default_weight)
            VALUES (:schemaId, :fieldPath, :key, :position, :defaultWeight)
            """.trimIndent(),
            options.toTypedArray(),
        )
    }

    private fun replaceLabels(labels: List<SchemaLabel>) {
        jdbc.update(
            "CREATE TEMP TABLE description_label_load (path text, option_key text, kind varchar(16), language varchar(3), text text) ON COMMIT DROP",
            NO_PARAMETERS,
        )
        jdbc.batchUpdate(
            "INSERT INTO description_label_load (path, option_key, kind, language, text) VALUES (:path, :optionKey, :kind, :language, :text)",
            labels.map { label ->
                MapSqlParameterSource()
                    .addValue("path", label.position.path.value)
                    .addValue("optionKey", label.position.optionKey.orEmpty())
                    .addValue("kind", label.kind.name)
                    .addValue("language", label.language)
                    .addValue("text", label.text)
            }.toTypedArray(),
        )
        // A row of another origin is left alone, even when the file has a text for its position.
        jdbc.update(
            """
            INSERT INTO description_label (path, option_key, kind, language, text, origin, updated_at)
            SELECT path, option_key, kind, language, text, '$BOTASCOPIA', now() FROM description_label_load
            ON CONFLICT (path, option_key, kind, language) DO UPDATE
                SET text = excluded.text, updated_at = excluded.updated_at
                WHERE description_label.origin = '$BOTASCOPIA' AND description_label.text <> excluded.text
            """.trimIndent(),
            NO_PARAMETERS,
        )
        jdbc.update(
            """
            DELETE FROM description_label l
            WHERE l.origin = '$BOTASCOPIA' AND NOT EXISTS (
                SELECT 1 FROM description_label_load n
                WHERE n.path = l.path AND n.option_key = l.option_key AND n.kind = l.kind AND n.language = l.language
            )
            """.trimIndent(),
            NO_PARAMETERS,
        )
    }

    private data class NodeRow(
        val path: String,
        val parentPath: String?,
        val key: String,
        val type: String,
        val openedBy: String?,
        val kind: FieldKind?,
        val unit: String?,
        val min: BigDecimal?,
        val max: BigDecimal?,
        val maxLength: Int?,
        val markdown: Boolean,
        val identifiesItem: Boolean,
    ) {
        fun definition(options: List<FieldOption>): FieldDefinition = when (kind) {
            FieldKind.WEIGHTED_CHOICE -> FieldDefinition.Choice(FieldDefinition.Choice.Mode.WEIGHTED, options)
            FieldKind.MULTIPLE_CHOICE -> FieldDefinition.Choice(FieldDefinition.Choice.Mode.MULTIPLE, options)
            FieldKind.SINGLE_CHOICE -> FieldDefinition.Choice(FieldDefinition.Choice.Mode.SINGLE, options)
            FieldKind.RANGE -> FieldDefinition.Range(unit, min, max)
            FieldKind.TEXT -> FieldDefinition.Text(maxLength, markdown)
            FieldKind.TAXON_NAME -> FieldDefinition.TaxonName
            FieldKind.PHOTO -> FieldDefinition.Photo
            null -> error("Field $path has no kind")
        }
    }

    private fun ResultSet.toNodeRow() = NodeRow(
        path = getString("path"),
        parentPath = getString("parent_path"),
        key = getString("key"),
        type = getString("type"),
        openedBy = getString("opened_by"),
        kind = getString("kind")?.let(FieldKind::valueOf),
        unit = getString("unit"),
        min = getBigDecimal("min_value"),
        max = getBigDecimal("max_value"),
        maxLength = getInt("max_length").takeUnless { wasNull() },
        markdown = getBoolean("markdown"),
        identifiesItem = getBoolean("identifies_item"),
    )

    private fun SchemaNode.typeName(): String = when (this) {
        is SchemaNode.Group -> GROUP
        is SchemaNode.RepeatableList -> LIST
        is SchemaNode.Field -> FIELD
    }

    private companion object {
        val NO_PARAMETERS = emptyMap<String, Any>()
        const val GROUP = "GROUP"
        const val LIST = "LIST"
        const val FIELD = "FIELD"
        const val BOTASCOPIA = "BOTASCOPIA"
    }
}
