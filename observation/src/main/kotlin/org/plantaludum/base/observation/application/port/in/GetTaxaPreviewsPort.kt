package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Query

/** Most distinct taxa one preview read may ask for. */
internal const val MAX_PREVIEW_TAXA = 20

/** The ids as received; the use case trims them, drops blanks and duplicates, then bounds them. */
internal data class GetTaxaPreviewsQuery(val taxonIds: List<String>) : Query

internal data class TaxaPreviewsRetrievedEvent(val previews: List<TaxonPreviewDtoOut>) : AppEvent()

@Schema(description = "The preview image of one taxon, or why there is none.")
internal data class TaxonPreviewDtoOut(
  @get:Schema(description = "Catalogue of Life id of the taxon.", example = "3W7ZK")
  val taxonId: String,
  val previewStatus: ObservationsAvailability,
  @get:Schema(description = "Set when the status is READY.", nullable = true)
  val previewMedia: MediaDtoOut?,
)

/**
 * Follow-up of a species search, served by the web adapter of this module only. It reads the cache
 * and the state of the fill queue: it never calls GBIF and never queues a fill.
 */
internal interface GetTaxaPreviewsPort {
  suspend fun getTaxaPreviews(query: GetTaxaPreviewsQuery): Either<ApplicationError, TaxaPreviewsRetrievedEvent>
}
