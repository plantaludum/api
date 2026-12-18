package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError
import java.nio.file.Path

/** The occurrences a download selects; the same filter drives the count and the request. */
internal data class GbifOccurrenceFilter(
    val datasetKey: String?,
    val selection: GbifTaxonSelection,
    val checklistKey: String,
    val licenses: List<String>,
    val humanObservationsOnly: Boolean = false,
) {
    constructor(datasetKey: String, rootTaxonKey: String, checklistKey: String, licenses: List<String>) :
        this(datasetKey, GbifTaxonSelection.Root(rootTaxonKey), checklistKey, licenses)

}

internal const val LEGACY_ENRICHMENT_DATASET = "50c9509d-22c7-4a22-a47d-8c48425ef4a7"

internal sealed interface GbifTaxonSelection {
    val keys: List<String>

    data class Root(val key: String) : GbifTaxonSelection {
        override val keys: List<String> get() = listOf(key)
    }

    class Species(keys: Collection<String>) : GbifTaxonSelection {
        override val keys = keys.distinct().sorted()

        init {
            require(this.keys.isNotEmpty())
        }
    }
}

internal data class GbifDownloadStatus(
    val key: String,
    val status: String,
    val totalRecords: Long?,
    val sizeBytes: Long?,
    val downloadLink: String?,
    val doi: String?,
)

/** GBIF occurrence downloads (predicate API, `DWCA` format), with the account of [request]. */
internal interface GbifDownloadPort {
    /** Live count of matching occurrences (occurrence search with `limit=0`). */
    suspend fun count(filter: GbifOccurrenceFilter): Either<WorkflowError, Long>

    /** The download key. */
    suspend fun request(filter: GbifOccurrenceFilter): Either<WorkflowError, String>

    suspend fun status(key: String): Either<WorkflowError, GbifDownloadStatus>

    /** Streams [url] to [target]; returns the number of bytes written. */
    suspend fun save(url: String, target: Path): Either<WorkflowError, Long>

    /** The predicate JSON sent to GBIF, for display before a request. */
    fun predicate(filter: GbifOccurrenceFilter): String
}
