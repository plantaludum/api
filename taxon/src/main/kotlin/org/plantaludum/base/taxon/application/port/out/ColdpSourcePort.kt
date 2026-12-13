package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError

/** One `NameUsage.tsv` row, columns read by header name. Empty cells are null. */
internal data class ColdpNameUsageRow(
    val id: String,
    val parentId: String?,
    val status: String,
    val rank: String?,
    val scientificName: String?,
    val authorship: String?,
    val kingdom: String?,
    val phylum: String?,
    val clazz: String?,
    val order: String?,
    val family: String?,
    val genus: String?,
)

/** One `VernacularName.tsv` row. Empty cells are null. */
internal data class ColdpVernacularNameRow(
    val taxonId: String,
    val sourceId: String?,
    val name: String?,
    val language: String?,
)

internal sealed interface ColdpLine<out T> {
    data class Row<T>(val value: T) : ColdpLine<T>

    /** A line the reader could not split into the header's columns, skipped and counted. */
    data class Malformed(val lineNumber: Long) : ColdpLine<Nothing>
}

/**
 * Streams the files of a ColDP archive. [onLine] is called once per data line and returns false to
 * stop reading. A file is never loaded whole into memory.
 */
internal interface ColdpSourcePort {
    fun readNameUsages(directory: String, onLine: (ColdpLine<ColdpNameUsageRow>) -> Boolean): Either<WorkflowError, Unit>

    /** Right without a call when the archive has no `VernacularName.tsv`. */
    fun readVernacularNames(directory: String, onLine: (ColdpLine<ColdpVernacularNameRow>) -> Boolean): Either<WorkflowError, Unit>
}
