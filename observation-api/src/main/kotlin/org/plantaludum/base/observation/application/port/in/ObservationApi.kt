package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.InfrastructureApplicationError
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

// Inputs
// Taxon ids are Catalogue of Life ids. GBIF is queried with them as `taxonKey` together with
// the Catalogue of Life `checklistKey`.
data class IngestObservationsForTaxonCommand(
    val taxonId: String,
    val limit: Int = 10,
): Command

data class GetImagesForTaxonQuery(
    val taxonId: String,
    val limit: Int = 10,
): Query

data class GetPreviewImagesForTaxaQuery(
    val taxonIds: List<String>,
): Query

/**
 * Observations to show for the species of one quiz.
 *
 * [fetchableTaxonIds] are the taxa that may be filled from GBIF: the caller passes only taxa it
 * knows are registered, so an unknown id never reaches GBIF. [pinned] maps a taxon to the
 * observation ids that the quiz author chose for it, in their order. [perTaxon] caps the
 * observations returned per taxon.
 */
data class GetObservationsForTaxaQuery(
    val taxonIds: List<String>,
    val fetchableTaxonIds: Set<String> = emptySet(),
    val pinned: Map<String, List<Long>> = emptyMap(),
    val perTaxon: Int = 3,
): Query

/**
 * Up to [perTaxon] images per taxon, read from the cache only. The images follow the selection of
 * [GetObservationsForTaxaQuery] without pinned observations: one displayable image per cached
 * observation, observations by ascending id.
 */
data class GetCachedImagesForTaxaQuery(
    val taxonIds: List<String>,
    val perTaxon: Int = 3,
): Query

/**
 * Up to [perTaxon] observations per taxon for one game, each with one displayable image, read from
 * the cache only. [seen] maps a taxon to the observation ids its player has already seen, from the
 * oldest to the latest.
 */
data class DrawPhotosForTaxaQuery(
    val taxonIds: List<String>,
    val perTaxon: Int,
    val seen: Map<String, List<Long>> = emptyMap(),
): Query

/**
 * Refreshes everything the observation cache knows about one taxon in a single GBIF pass:
 * missing observations (media backfill) and the licences of already-cached media.
 *
 * [force] bypasses the anti-retry guard (operational control); it never bypasses the
 * non-degradation rule that keeps a known licence from being replaced by an unknown one.
 * [maxNewObservations] overrides the per-taxon ceiling of new observations for this call only
 * (the admin ingestion endpoint keeps its historical `limit` parameter); null uses the configured
 * ceiling.
 * [fetchTarget] and [fetchPages] bound the GBIF search for this call: the usable observations to
 * collect and the pages to read for them. Null keeps the defaults of the CLI backfill (300 and 3);
 * the quiz detail read-through asks for less.
 */
data class RefreshTaxonMediaCommand(
    val taxonId: String,
    val force: Boolean = false,
    val maxNewObservations: Int? = null,
    val fetchTarget: Int? = null,
    val fetchPages: Int? = null,
): Command

/**
 * Previews of the taxa of one page of a species search. [requesterKey] identifies the user who
 * searches, so that their newest search replaces the fills their previous one still waits for; it
 * is opaque to the observation context.
 */
data class GetSearchPreviewsQuery(
    val taxonIds: List<String>,
    val requesterKey: String,
): Query

// Events
sealed interface ObservationEvent

data class ObservationsIngestedEvent(
    val taxonId: String,
    val ingestedCount: Int,
): AppEvent(), ObservationEvent

data class TaxonMediaRefreshedEvent(
    val taxonId: String,
    val outcome: RefreshOutcome,
    val observationsAdded: Int = 0,
    val mediaLicensesUpdated: Int = 0,
    /** Cached observations that GBIF no longer returned in the refresh window. */
    val mediaNotRefreshed: Int = 0,
    val detail: String? = null,
    /** Cached observations whose time, place name, institution or source URL changed. */
    val occurrencesDetailUpdated: Int = 0,
): AppEvent(), ObservationEvent

data class ImagesRetrievedEvent(
    val taxonId: String,
    val images: List<MediaDtoOut>,
): AppEvent(), ObservationEvent

/** One reusable preview image per taxon; taxa with no cached reusable media are simply absent. */
data class PreviewImagesRetrievedEvent(
    val previews: Map<String, MediaDtoOut>,
): AppEvent(), ObservationEvent

/** Taxa with no cached reusable image are absent from [byTaxon]. */
data class CachedImagesRetrievedEvent(
    val byTaxon: Map<String, List<MediaDtoOut>>,
): AppEvent(), ObservationEvent

/** One entry per requested taxon. */
data class ObservationsForTaxaRetrievedEvent(
    val byTaxon: Map<String, TaxonObservationsDto>,
): AppEvent(), ObservationEvent

/** One entry per requested taxon; a taxon without a cached displayable image has an empty list. */
data class PhotosDrawnEvent(
    val byTaxon: Map<String, List<SpeciesObservationDtoOut>>,
): AppEvent(), ObservationEvent

/** One entry per requested taxon. */
data class SearchPreviewsRetrievedEvent(
    val byTaxon: Map<String, TaxonPreviewDto>,
): AppEvent(), ObservationEvent

// Errors
sealed interface ObservationError: ApplicationError

data class GbifUnavailableError(
    override val message: String,
): ObservationError, InfrastructureApplicationError {
    override val code = "GBIF_UNAVAILABLE"
    override val metadata: Map<String, String> = emptyMap()
}

interface ObservationApi {
    /** Best-effort pre-warm: fetches up to [IngestObservationsForTaxonCommand.limit] observations for a taxon. */
    suspend fun ingestObservationsForTaxon(command: IngestObservationsForTaxonCommand): Either<ApplicationError, ObservationsIngestedEvent>

    /** Read-through: serves cached images, topping up from GBIF first if the cache is insufficient. */
    suspend fun getImagesForTaxon(query: GetImagesForTaxonQuery): Either<ApplicationError, ImagesRetrievedEvent>

    /**
     * Batch, cache-only: at most one reusable preview image per taxon, drawn from what's already
     * stored. Never tops up from GBIF, so a cold-cache taxon just has no entry — meant for cheaply
     * decorating listings (e.g. quiz search) without coupling their latency to GBIF.
     */
    suspend fun getPreviewImagesForTaxa(query: GetPreviewImagesForTaxaQuery): Either<ApplicationError, PreviewImagesRetrievedEvent>

    /**
     * Guarded refresh of one taxon's media cache. A single GBIF pass adds observations we do not
     * have yet and re-parses the licences of those we do, so backfill (A) and licence repair (C)
     * can never diverge. Failures are reported as [RefreshOutcome.FAILED] in the event, never as a
     * thrown exception, so a batch caller can keep going.
     */
    suspend fun refreshTaxonMedia(command: RefreshTaxonMediaCommand): Either<ApplicationError, TaxonMediaRefreshedEvent>

    /**
     * Up to [GetObservationsForTaxaQuery.perTaxon] observations per taxon, each with one
     * displayable image: pinned first, then the cache by ascending id. A fetchable taxon with
     * nothing to show is filled from GBIF in the background, guarded by the anti-retry TTLs and
     * paced for the whole process; the call waits for it a bounded time and otherwise answers
     * PENDING. Unlike [getPreviewImagesForTaxa] (cache only) it may write the cache; unlike
     * [getImagesForTaxon] its GBIF calls are guarded.
     */
    suspend fun getObservationsForTaxa(query: GetObservationsForTaxaQuery): Either<ApplicationError, ObservationsForTaxaRetrievedEvent>

    /**
     * Batch, cache-only: up to [GetCachedImagesForTaxaQuery.perTaxon] reusable images per taxon.
     * It never calls GBIF and never writes the cache, so an interactive search can decorate its
     * results without depending on GBIF. A cold-cache taxon has no entry. Unlike
     * [getPreviewImagesForTaxa] it returns several images; unlike [getObservationsForTaxa] it does
     * not fill a cold taxon.
     */
    suspend fun getCachedImagesForTaxa(query: GetCachedImagesForTaxaQuery): Either<ApplicationError, CachedImagesRetrievedEvent>

    /**
     * Batch, cache-only: up to [DrawPhotosForTaxaQuery.perTaxon] observations per taxon, drawn at
     * random, those not in [DrawPhotosForTaxaQuery.seen] first; the seen ones complete a short
     * list, the oldest seen first. It never calls GBIF and never writes. Unlike
     * [getObservationsForTaxa] the choice changes at each call and pinned observations have no
     * priority.
     */
    suspend fun drawPhotosForTaxa(query: DrawPhotosForTaxaQuery): Either<ApplicationError, PhotosDrawnEvent>

    /**
     * Previews of a search page: the cached image of each taxon, and a background fill from GBIF
     * for a taxon without one. It never waits for a fill and never calls GBIF during the call, but
     * it may queue one.
     */
    suspend fun getSearchPreviews(query: GetSearchPreviewsQuery): Either<ApplicationError, SearchPreviewsRetrievedEvent>
}
