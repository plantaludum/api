package org.plantaludum.base.speciesdescription.application.port.out

import arrow.core.Either
import org.plantaludum.base.speciesdescription.domain.DataPath
import org.plantaludum.base.speciesdescription.domain.DescriptionSource
import org.plantaludum.base.speciesdescription.domain.FieldValue
import org.plantaludum.base.speciesdescription.domain.SchemaPath

/** A value accepted for the load. [line] orders two values of one taxon and path: the last wins. */
internal data class StagedValue(
    val line: Long,
    val taxonId: String,
    val path: DataPath,
    val fieldPath: SchemaPath,
    val value: FieldValue,
    val verified: Boolean,
    val sources: List<DescriptionSource>,
)

internal data class DescriptionMergeCounts(
    /** Staged values replaced by a later value of the same taxon and path. */
    val duplicates: Long,
    val inserted: Long,
    val updated: Long,
    val unchanged: Long,
    val keptOutsideFile: Long,
)

/**
 * One load of description values, in one database transaction: values are staged as they are
 * read, then [DescriptionLoadSession.merge] writes them. Nothing is written when the block
 * returns a Left or throws.
 */
internal interface DescriptionBulkLoadPort {
    suspend fun <T> load(block: (DescriptionLoadSession) -> Either<DescriptionFailure, T>): Either<DescriptionFailure, T>
}

internal interface DescriptionLoadSession {
    fun stage(value: StagedValue)

    /**
     * Writes the staged values by taxon and path, with their sources. A stored value the load
     * does not hold is kept.
     */
    fun merge(): Either<DescriptionFailure, DescriptionMergeCounts>
}
