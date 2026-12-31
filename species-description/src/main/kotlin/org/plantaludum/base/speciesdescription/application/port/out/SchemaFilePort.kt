package org.plantaludum.base.speciesdescription.application.port.out

import arrow.core.Either
import org.plantaludum.base.speciesdescription.domain.DescriptionSchema
import org.plantaludum.base.speciesdescription.domain.SchemaLabel

/** A schema file read whole: one version of the schema and its French texts. */
internal data class SchemaFile(
    val schema: DescriptionSchema,
    val labels: List<SchemaLabel>,
)

/** Reads the JSON document the schema script writes. */
internal interface SchemaFilePort {
    /**
     * Left [DescriptionFailure.InvalidInput] names every problem of a file that is missing, has
     * an unknown format version or is not a valid schema.
     */
    fun read(path: String): Either<DescriptionFailure, SchemaFile>
}
