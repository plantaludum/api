package org.plantaludum.base.observation.application.port.`in`

import arrow.core.Either
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Query

/** [page] as received: it brings a page or a size out of range back into range itself. */
internal data class GetPhotoSourcesQuery(val page: PageQuery = PageQuery()) : Query

internal data class PhotoSourcesRetrievedEvent(val sources: PhotoSourcePageDtoOut) : AppEvent()

@Schema(
  description = "A GBIF dataset that at least one stored displayable photo comes from. Only `datasetKey` and `url` " +
    "are always set: the other fields are missing while the dataset has not been read from GBIF, and each one is " +
    "missing when GBIF does not give it.",
)
@JsonInclude(JsonInclude.Include.NON_NULL)
internal data class PhotoSourceDtoOut(
  @get:Schema(description = "GBIF key of the dataset.", example = "50c9509d-22c7-4a22-a47d-8c48425ef4a7")
  val datasetKey: String,
  @get:Schema(description = "Title of the dataset.", example = "iNaturalist Research-grade Observations", nullable = true)
  val title: String?,
  @get:Schema(description = "Name of the organization that publishes the dataset.", example = "iNaturalist.org", nullable = true)
  val publisher: String?,
  @get:Schema(description = "DOI of the dataset, without the resolver address.", example = "10.15468/ab3s5x", nullable = true)
  val doi: String?,
  @get:Schema(
    description = "Licence of the dataset, with the same codes as the licence of a photo: `CC0`, `CC_BY`, `CC_BY_NC`, " +
      "`CC_BY_SA` or `CC_BY_NC_SA`. Missing when the licence that GBIF gives is none of them.",
    example = "CC_BY_NC",
    nullable = true,
  )
  val licenseType: String?,
  @get:Schema(
    description = "Citation text given by GBIF, as read at most 30 days ago. It holds the date of that reading.",
    example = "iNaturalist contributors, iNaturalist (2026). iNaturalist Research-grade Observations. iNaturalist.org. " +
      "Occurrence dataset https://doi.org/10.15468/ab3s5x accessed via GBIF.org on 2026-12-25.",
    nullable = true,
  )
  val citation: String?,
  @get:Schema(
    description = "Address of the dataset: `https://doi.org/` followed by its DOI, or its page on GBIF " +
      "(`https://www.gbif.org/dataset/` followed by its key) when it has no DOI.",
    example = "https://doi.org/10.15468/ab3s5x",
  )
  val url: String,
)

/**
 * Concrete page envelope returned by `GET /api/v1/observations/photo-sources`. It mirrors the
 * runtime's `PagedResult` field for field, so that the published OpenAPI and the generated SDK
 * describe the page actually served.
 */
@Schema(description = "A page of photo sources; `totalPages` derives from `totalElements` and `size`.")
internal data class PhotoSourcePageDtoOut(
  @get:Schema(description = "Sources of this page, by title without regard to case, then by dataset key; the sources without a title come last.")
  val items: List<PhotoSourceDtoOut>,
  @get:Schema(description = "Zero-based page index actually served (clamped to >= 0).", example = "0")
  val page: Int,
  @get:Schema(description = "Page size actually served (clamped to 1..100).", example = "20")
  val size: Int,
  @get:Schema(description = "Number of sources, across all pages.", example = "45")
  val totalElements: Long,
  @get:Schema(description = "Number of pages for this size.", example = "3")
  val totalPages: Int,
)

/**
 * The datasets of the stored displayable photos. It reads stored data only: it never calls GBIF.
 */
internal interface GetPhotoSourcesPort {
  suspend fun getPhotoSources(query: GetPhotoSourcesQuery): Either<ApplicationError, PhotoSourcesRetrievedEvent>
}
