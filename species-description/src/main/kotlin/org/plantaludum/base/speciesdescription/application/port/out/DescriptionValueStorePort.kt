package org.plantaludum.base.speciesdescription.application.port.out

import arrow.core.Either
import org.plantaludum.base.speciesdescription.domain.DataPath
import org.plantaludum.base.speciesdescription.domain.DescriptionSource
import org.plantaludum.base.speciesdescription.domain.FieldValue
import org.plantaludum.base.speciesdescription.domain.SchemaPath

internal data class StoredValue(
    val path: DataPath,
    val value: FieldValue,
    val verified: Boolean,
    /** In the order they were given. */
    val sources: List<DescriptionSource>,
)

/** Stored values that share a field and a content. [value] is null when it cannot be read. */
internal data class StoredValueGroup(
    val fieldPath: SchemaPath,
    val value: FieldValue?,
    val count: Long,
)

internal interface DescriptionValueStorePort {
    /** Every stored value of a taxon that can be read, whatever the current schema. */
    suspend fun valuesOf(taxonId: String): Either<DescriptionFailure, List<StoredValue>>

    /** Every stored value of every taxon, grouped by field and content. */
    suspend fun valueGroups(): Either<DescriptionFailure, List<StoredValueGroup>>
}
