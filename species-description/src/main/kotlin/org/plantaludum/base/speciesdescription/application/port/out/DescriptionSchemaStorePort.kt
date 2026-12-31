package org.plantaludum.base.speciesdescription.application.port.out

import arrow.core.Either
import org.plantaludum.base.speciesdescription.domain.DescriptionSchema
import org.plantaludum.base.speciesdescription.domain.SchemaLabel
import org.plantaludum.base.speciesdescription.domain.SchemaLabels
import java.time.Instant

/**
 * What identifies the stored schema and its texts at one moment: it changes when another schema
 * becomes current and when a text is added, changed or removed.
 */
internal data class SchemaRevision(
    /** Null while no schema is loaded. */
    val schemaId: Long?,
    val labelCount: Long,
    val labelsUpdatedAt: Instant?,
)

internal data class StoredSchema(
    val revision: SchemaRevision,
    val schema: DescriptionSchema,
    val labels: SchemaLabels,
)

internal interface DescriptionSchemaStorePort {
    /** One small query, cheap enough to run on every read. */
    suspend fun revision(): Either<DescriptionFailure, SchemaRevision>

    /** The current schema with the texts of every language, null while no schema is loaded. */
    suspend fun current(): Either<DescriptionFailure, StoredSchema?>

    /**
     * Makes [schema] the current one, in one transaction. [labels] replace the texts that came
     * from Botascopia: the texts of positions [schema] no longer has are removed, and a text
     * added in Plantaludum is never changed or removed. Earlier versions and every value stay.
     */
    suspend fun replaceCurrent(schema: DescriptionSchema, labels: List<SchemaLabel>): Either<DescriptionFailure, Unit>
}
