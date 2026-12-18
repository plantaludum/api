package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError
import java.time.LocalDate
import java.time.LocalTime

/** An occurrence whose fields are already parsed, kept for the merge. */
internal data class StagedOccurrence(
    val gbifId: Long,
    val taxonKey: String?,
    val acceptedTaxonKey: String?,
    val datasetKey: String?,
    val eventDate: LocalDate?,
    val eventTime: LocalTime?,
    val recordedBy: String?,
    val decimalLatitude: Double?,
    val decimalLongitude: Double?,
    val countryCode: String?,
    val locality: String?,
    val institutionCode: String?,
    val sourceUrl: String?,
    /** Licence of the record, the fallback of a media item that declares none; null when unknown. */
    val licenseType: String?,
    val occurrenceStatus: String? = null,
    val basisOfRecord: String? = null,
    val speciesHint: String? = null,
)

/** A still image with a web URL; [licenseType] is null when the media item declares no known licence. */
/** Message of the error for an archive the referential cannot attribute: holding it is right, retrying is not. */
internal const val ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH = "ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH"

internal data class StagedMedia(
    val gbifId: Long,
    val url: String,
    val licenseType: String?,
    val rightsHolder: String?,
    val createdDate: LocalDate?,
    val recoveredFromMalformedLine: Boolean = false,
)

internal data class ObservationMergeCounts(
    val unknownTaxon: Long,
    val withoutMedia: Long,
    val inserted: Long,
    val updated: Long,
    val mediaWritten: Long,
    val withoutSpecies: Long,
)

/**
 * One import of observations. Rows are staged in temporary tables as they are read; [ObservationLoadSession.merge]
 * then writes them in batches, each committed on its own, so that a run stopped half-way can
 * simply be restarted: the upsert on `gbif_id` makes a second pass idempotent.
 */
internal interface ObservationBulkLoadPort {
    suspend fun <T> load(block: suspend (ObservationLoadSession) -> Either<WorkflowError, T>): Either<WorkflowError, T>
}

internal interface ObservationLoadSession {
    fun stageOccurrence(occurrence: StagedOccurrence)
    fun stageMedia(media: StagedMedia)

    /**
     * Declares an unreadable line about an occurrence: the merge removes none of its stored media.
     * It also does not write the media at [url], or any media when [url] is null.
     */
    fun rejectMedia(gbifId: Long, url: String?)

    /** Ends the staging; the staged rows are committed and the taxon keys can be read. */
    fun endStaging()

    /** The taxon keys of the first [count] staged occurrences, in file order. */
    fun sampleTaxonKeys(count: Int): List<String>

    /** Every distinct taxon key staged (`taxonKey` and `acceptedTaxonKey`), in batches of [batchSize]. */
    fun distinctTaxonKeys(batchSize: Int, onBatch: (List<String>) -> Unit)

    /** Records which taxon keys the referential knows, with their species (null above the species rank). */
    fun stageKnownTaxa(speciesByTaxon: Map<String, String?>)

    /**
     * Writes the staged occurrences in batches of [batchSize] file lines, each in its own
     * transaction: upsert on `gbif_id`, then replacement of the media of the written observations.
     */
    fun merge(batchSize: Int, acceptedLicenses: Set<String>): Either<WorkflowError, ObservationMergeCounts>

    fun mergeTaxonObservationsEnrichmentBatch(
        lease: BatchLease,
        datasetKey: String?,
        acceptedLicenses: Set<String>,
        malformedRows: Long,
        malformedMedia: Long,
    ): Either<WorkflowError, Unit> = error("This session does not support enrichment archive imports")
}
