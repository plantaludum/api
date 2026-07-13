package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.InfrastructureApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

// Inputs
// No separate gbifUsageKey: GBIF is Plantaludum's reference taxonomy, so a taxon's
// own id already IS its GBIF usage key (see taxon's RegisterTaxonUseCase).
data class IngestObservationsForTaxonCommand(
    val taxonId: Long,
    val limit: Int = 10,
): Command

data class GetImagesForTaxonQuery(
    val taxonId: Long,
    val limit: Int = 10,
): Query

data class GetPreviewImagesForTaxaQuery(
    val taxonIds: List<Long>,
): Query

// Events
sealed interface ObservationEvent

data class ObservationsIngestedEvent(
    val taxonId: Long,
    val ingestedCount: Int,
): AppEvent(), ObservationEvent

data class ImagesRetrievedEvent(
    val taxonId: Long,
    val images: List<MediaDtoOut>,
): AppEvent(), ObservationEvent

/** One reusable preview image per taxon; taxa with no cached reusable media are simply absent. */
data class PreviewImagesRetrievedEvent(
    val previews: Map<Long, MediaDtoOut>,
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
}
