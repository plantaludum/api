package org.plantaludum.base.speciesdescription.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaLoadReport
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaLoadedEvent
import org.plantaludum.base.speciesdescription.application.port.`in`.LoadDescriptionSchemaCommand
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionSchemaStorePort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionValueStorePort
import org.plantaludum.base.speciesdescription.application.port.out.SchemaFilePort
import org.plantaludum.base.speciesdescription.application.port.out.StoredValueGroup
import org.plantaludum.base.speciesdescription.domain.DescriptionSchema
import org.plantaludum.base.speciesdescription.domain.FieldDefinition
import org.plantaludum.base.speciesdescription.domain.SchemaDifferences
import org.plantaludum.base.speciesdescription.domain.ValueRefusal
import org.plantaludum.base.speciesdescription.domain.check
import org.plantaludum.common.application.error.ApplicationError

/**
 * Loads a schema file as the current schema.
 *
 * A file whose commit is the current one is reported as unchanged and nothing is written, even
 * when its content differs. Stored values are never changed: those the schema of the file does
 * not define are counted by reason and stay stored.
 */
internal class LoadDescriptionSchemaUseCase(
    private val schemaFile: SchemaFilePort,
    private val schemaStore: DescriptionSchemaStorePort,
    private val valueStore: DescriptionValueStorePort,
) {
    suspend fun execute(command: LoadDescriptionSchemaCommand): Either<ApplicationError, DescriptionSchemaLoadedEvent> = either {
        val file = schemaFile.read(command.path).mapLeft { it.toApplicationError() }.bind()
        val previous = schemaStore.current().mapLeft { it.toApplicationError() }.bind()?.schema
        val schema = file.schema

        if (previous?.version?.commit == schema.version.commit) {
            return@either DescriptionSchemaLoadedEvent(report(schema, NO_DIFFERENCE, emptyMap(), unchanged = true, command.dryRun))
        }

        val notDefined = valueStore.valueGroups().mapLeft { it.toApplicationError() }.bind().notDefinedBy(schema)
        if (!command.dryRun) {
            schemaStore.replaceCurrent(schema, file.labels).mapLeft { it.toApplicationError() }.bind()
        }
        DescriptionSchemaLoadedEvent(report(schema, schema.differencesFrom(previous), notDefined, unchanged = false, command.dryRun))
    }

    private fun List<StoredValueGroup>.notDefinedBy(schema: DescriptionSchema): Map<String, Long> {
        val counts = linkedMapOf<String, Long>()
        forEach { group ->
            val field = schema.field(group.fieldPath)
            val reason = when {
                field == null -> FIELD_REMOVED
                group.value == null -> KIND_CHANGED
                else -> field.check(group.value).fold(
                    { refusal -> if (refusal == ValueRefusal.UNKNOWN_OPTION) OPTION_REMOVED else KIND_CHANGED },
                    { null },
                )
            }
            if (reason != null) counts.merge(reason, group.count, Long::plus)
        }
        return counts
    }

    private fun report(
        schema: DescriptionSchema,
        differences: SchemaDifferences,
        valuesNotDefined: Map<String, Long>,
        unchanged: Boolean,
        dryRun: Boolean,
    ): DescriptionSchemaLoadReport {
        val fields = schema.fields
        return DescriptionSchemaLoadReport(
            sourceRepository = schema.version.repository,
            sourceRef = schema.version.ref,
            sourceCommit = schema.version.commit,
            sourceCommittedAt = schema.version.committedAt,
            unchanged = unchanged,
            nodes = schema.nodes.size,
            fields = fields.size,
            options = fields.sumOf { (it.definition as? FieldDefinition.Choice)?.options?.size ?: 0 },
            fieldsAdded = differences.fieldsAdded,
            fieldsRemoved = differences.fieldsRemoved,
            fieldsKindChanged = differences.fieldsKindChanged,
            optionsAdded = differences.optionsAdded,
            optionsRemoved = differences.optionsRemoved,
            valuesNotDefined = valuesNotDefined,
            dryRun = dryRun,
        )
    }

    private companion object {
        val NO_DIFFERENCE = SchemaDifferences(0, 0, 0, 0, 0)

        const val FIELD_REMOVED = "field removed"
        const val KIND_CHANGED = "kind changed"
        const val OPTION_REMOVED = "option removed"
    }
}
