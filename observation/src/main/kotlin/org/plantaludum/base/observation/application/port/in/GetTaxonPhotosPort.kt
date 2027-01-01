package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Query

/** [page] as received: it brings a page or a size out of range back into range itself. */
internal data class GetTaxonPhotosQuery(val taxonId: String, val page: PageQuery = PageQuery()) : Query

internal data class TaxonPhotosRetrievedEvent(val photos: TaxonPhotoPageDtoOut) : AppEvent()

/**
 * Concrete page envelope returned by `GET /api/v1/observations/taxa/{taxonId}/photos`. It mirrors
 * the runtime's `PagedResult` field for field and adds [pending], so that the published OpenAPI
 * and the generated SDK describe the page actually served.
 */
@Schema(
  description = "A page of the photos of a taxon, one item per observation; `totalPages` derives from `totalElements` " +
    "and `size`.",
)
internal data class TaxonPhotoPageDtoOut(
  @get:Schema(description = "Observations of this page, each with one displayable image: the most recent observation date first, then the highest observation id.")
  val items: List<SpeciesObservationDtoOut>,
  @get:Schema(description = "Zero-based page index actually served (clamped to >= 0).", example = "0")
  val page: Int,
  @get:Schema(description = "Page size actually served (clamped to 1..100).", example = "20")
  val size: Int,
  @get:Schema(description = "Number of stored observations of the taxon with a displayable image, across all pages.", example = "45")
  val totalElements: Long,
  @get:Schema(description = "Number of pages for this size.", example = "3")
  val totalPages: Int,
  @get:Schema(
    description = "True while photos of this taxon are being fetched from GBIF: a fetch is waiting or running when the " +
      "API answers. Reading again a few seconds later can then return more photos. False when nothing is being fetched.",
    example = "false",
  )
  val pending: Boolean,
)

/**
 * The stored photos of one taxon, by pages, served by the web adapter of this module only. It
 * never calls GBIF during the call; it may queue a guarded background fetch and wait a bounded
 * time for it.
 */
internal interface GetTaxonPhotosPort {
  suspend fun getTaxonPhotos(query: GetTaxonPhotosQuery): Either<ApplicationError, TaxonPhotosRetrievedEvent>
}
