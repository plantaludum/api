package org.plantaludum.base.observation.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.observation.adapter.`in`.web.V1ObservationPaths
import org.plantaludum.base.observation.application.port.`in`.DEFAULT_RANDOM_IMAGES
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.GetPhotoSourcesPort
import org.plantaludum.base.observation.application.port.`in`.GetPhotoSourcesQuery
import org.plantaludum.base.observation.application.port.`in`.GetRandomImagesPort
import org.plantaludum.base.observation.application.port.`in`.GetRandomImagesQuery
import org.plantaludum.base.observation.application.port.`in`.MAX_RANDOM_IMAGES
import org.plantaludum.base.observation.application.port.`in`.GetTaxaPreviewsPort
import org.plantaludum.base.observation.application.port.`in`.GetTaxaPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.GetTaxonPhotosPort
import org.plantaludum.base.observation.application.port.`in`.GetTaxonPhotosQuery
import org.plantaludum.base.observation.application.port.`in`.MAX_PREVIEW_TAXA
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsDtoOut
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.PhotoSourcePageDtoOut
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonPhotoPageDtoOut
import org.plantaludum.base.observation.application.port.`in`.TaxonPreviewDtoOut
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.AuthorizationApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.pagination.DEFAULT_PAGE_SIZE
import org.plantaludum.common.application.pagination.MAX_PAGE_SIZE
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.error.ValidationApplicationError
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "observations", description = "Taxon media (images) served from a GBIF-backed cache.")
@RestController
class ObservationController internal constructor(
  private val observationApi: ObservationApi,
  private val getTaxaPreviewsPort: GetTaxaPreviewsPort,
  private val getRandomImagesPort: GetRandomImagesPort,
  private val getPhotoSourcesPort: GetPhotoSourcesPort,
  private val getTaxonPhotosPort: GetTaxonPhotosPort,
) {

  @Operation(
    operationId = "getRandomImages",
    summary = "Draw random photos of distinct species",
    description = "Displayable photos drawn at random from the stored observations, at most one per " +
      "species, each with its credit and licence. No pagination and no stable order: two calls " +
      "usually differ. The list is shorter, or empty, when fewer species have a displayable photo. " +
      "It reads the stored photos only, never calls GBIF and never queues a fetch. Public: no token " +
      "is needed. Rate limited per client address.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "At most `limit` photos of distinct species.",
    content = [Content(array = ArraySchema(schema = Schema(implementation = MediaDtoOut::class)))],
  )
  @ApiResponse(
    responseCode = "400",
    description = "A limit outside 1 to $MAX_RANDOM_IMAGES (VALIDATION_ERROR).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "429",
    description = "Too many requests from this client address (TOO_MANY_REQUESTS). The `Retry-After` " +
      "header gives the seconds to wait.",
    headers = [Header(name = "Retry-After", description = "Seconds to wait before the next request.", schema = Schema(type = "integer"))],
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1ObservationPaths.GET_RANDOM_IMAGES)
  suspend fun getRandomImages(
    @Parameter(description = "Number of photos, 1 to $MAX_RANDOM_IMAGES.", example = "8")
    @RequestParam(defaultValue = "$DEFAULT_RANDOM_IMAGES") limit: Int,
  ): ResponseEntity<*> =
    getRandomImagesPort.getRandomImages(GetRandomImagesQuery(limit))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.images) })

  @Operation(
    operationId = "getPhotoSources",
    summary = "List the GBIF datasets of the displayable photos",
    description = "The GBIF datasets that at least one stored displayable photo comes from, so that they can be " +
      "cited. A dataset that has not been read from GBIF yet is listed with its key and its GBIF address only. " +
      "The list follows the stored photos with a delay of up to one hour. Paginated with `page` and `size`; a " +
      "value out of range is brought back into range, so no parameter value is refused, and a page after the " +
      "last one is empty. Default order: title without regard to case, then dataset key, the datasets without a " +
      "title last. It reads stored data only and never calls GBIF. Public: no token is needed, and the content " +
      "is the same with one. Rate limited per client address.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "One page of sources, possibly empty.",
    content = [Content(schema = Schema(implementation = PhotoSourcePageDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "429",
    description = "Too many requests from this client address (TOO_MANY_REQUESTS). The `Retry-After` " +
      "header gives the seconds to wait.",
    headers = [Header(name = "Retry-After", description = "Seconds to wait before the next request.", schema = Schema(type = "integer"))],
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1ObservationPaths.GET_PHOTO_SOURCES)
  suspend fun getPhotoSources(
    @Parameter(description = "Zero-based page index; a negative value is read as 0.", example = "0")
    @RequestParam(defaultValue = "0") page: Int,
    @Parameter(description = "Page size, 1 to $MAX_PAGE_SIZE; a value out of range is brought back into it.", example = "20")
    @RequestParam(defaultValue = "$DEFAULT_PAGE_SIZE") size: Int,
  ): ResponseEntity<*> =
    getPhotoSourcesPort.getPhotoSources(GetPhotoSourcesQuery(PageQuery(page, size)))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.sources) })

  @Operation(
    operationId = "getTaxaPreviews",
    summary = "Get the preview images of several taxa",
    description = "Follow-up of a species search whose items are PENDING: the cached preview image " +
      "of each taxon, or whether one is still being fetched. It reads the cache only, never calls " +
      "GBIF and never queues a fetch. One entry per distinct id, in the order of first appearance; " +
      "an unknown id is UNAVAILABLE. Authenticated, no specific role.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "One entry per distinct taxon id.",
    content = [Content(array = ArraySchema(schema = Schema(implementation = TaxonPreviewDtoOut::class)))],
  )
  @ApiResponse(
    responseCode = "400",
    description = "No id, or more than $MAX_PREVIEW_TAXA distinct ids.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(responseCode = "401", description = "No valid token.")
  @GetMapping(V1ObservationPaths.GET_TAXA_PREVIEWS)
  suspend fun getPreviews(
    @Parameter(
      description = "Catalogue of Life ids, 1 to $MAX_PREVIEW_TAXA distinct ones; blank and repeated " +
        "values are ignored.",
      example = "3W7ZK",
    )
    @RequestParam taxonIds: List<String>,
  ): ResponseEntity<*> =
    getTaxaPreviewsPort.getTaxaPreviews(GetTaxaPreviewsQuery(taxonIds))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.previews) })

  /**
   * Read-through cache lookup, not a taxon-existence check: an unknown or
   * not-yet-registered [taxonId] simply yields an empty list (GBIF's search
   * returns nothing for it too) rather than a 404 -- there's no cheap local
   * way to tell "not a real taxon" apart from "no images yet", and both
   * cases have the same reasonable response.
   */
  @Operation(
    operationId = "getTaxonImages",
    summary = "List images for a taxon",
    description = "Returns cached images for a taxon, topping up from GBIF when the cache is thin. " +
      "An unknown taxon yields an empty list rather than a 404.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "Images for the taxon (possibly empty).",
    content = [Content(array = ArraySchema(schema = Schema(implementation = MediaDtoOut::class)))],
  )
  @GetMapping(V1ObservationPaths.GET_IMAGES)
  suspend fun getImages(
    @Parameter(description = "Catalogue of Life id of the taxon.", example = "3W7ZK") @PathVariable taxonId: String,
    @Parameter(description = "Maximum number of images to return.", example = "12")
    @RequestParam(defaultValue = "12") limit: Int,
  ): ResponseEntity<*> =
    observationApi.getImagesForTaxon(GetImagesForTaxonQuery(taxonId = taxonId, limit = limit))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.images) })

  @Operation(
    operationId = "getTaxonPhotos",
    summary = "List the photos of a taxon",
    description = "The stored observations of a taxon that have a displayable photo, one item per observation with " +
      "one image, its credit and licence, the date and, when known, the local time, the country code, the place name " +
      "and the institution. The observations of a lower taxon, such as a variety, count for their species. " +
      "Coordinates and the address of the source page are not served. Paginated with `page` and `size`; a value out " +
      "of range is brought back into range, so no parameter value is refused, and a page after the last one is " +
      "empty with the real total. Default order: observation date, the most recent first, then observation id, the " +
      "highest first, so that two reads of unchanged data give the same order. An id that no taxon has, or a taxon " +
      "without a stored photo, answers an empty page, never a 404. The read serves stored photos only and never " +
      "calls GBIF during the request. A read of the first page of a species of the taxonomic reference that has " +
      "fewer than 20 such observations queues a guarded background fetch from GBIF; when the species has none, the " +
      "read waits for that fetch for at most a few seconds, then serves what is stored. `pending` tells whether a " +
      "fetch is still waiting or running: reading again later then returns the photos stored in the meantime. " +
      "Public: no token is needed, and the content is the same with one, whatever the roles. Rate limited per " +
      "client address.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "One page of photos, possibly empty.",
    content = [Content(schema = Schema(implementation = TaxonPhotoPageDtoOut::class))],
  )
  @ApiResponse(responseCode = "401", description = "A token was sent and is invalid or expired.", content = [Content()])
  @ApiResponse(
    responseCode = "429",
    description = "Too many requests from this client address (TOO_MANY_REQUESTS). The `Retry-After` " +
      "header gives the seconds to wait.",
    headers = [Header(name = "Retry-After", description = "Seconds to wait before the next request.", schema = Schema(type = "integer"))],
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1ObservationPaths.GET_PHOTOS)
  suspend fun getPhotos(
    @Parameter(description = "Catalogue of Life id of the taxon.", example = "3W7ZK") @PathVariable taxonId: String,
    @Parameter(description = "Zero-based page index; a negative value is read as 0.", example = "0")
    @RequestParam(defaultValue = "0") page: Int,
    @Parameter(description = "Page size, 1 to $MAX_PAGE_SIZE; a value out of range is brought back into it.", example = "20")
    @RequestParam(defaultValue = "$DEFAULT_PAGE_SIZE") size: Int,
  ): ResponseEntity<*> =
    getTaxonPhotosPort.getTaxonPhotos(GetTaxonPhotosQuery(taxonId, PageQuery(page, size)))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.photos) })

  /** Manual/forced refresh -- operational control, not something a regular user should trigger at will. */
  @Operation(
    operationId = "ingestTaxonObservations",
    summary = "Ingest observations for a taxon",
    description = "Forces a best-effort pre-warm of a taxon's media cache from GBIF. Admin only.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "How many observations were ingested.",
    content = [Content(schema = Schema(implementation = IngestObservationsDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "500",
    description = "GBIF is unavailable (GBIF_UNAVAILABLE).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @PostMapping(V1ObservationPaths.INGEST_OBSERVATIONS)
  @PreAuthorize(HasRole.ADMIN)
  suspend fun ingest(
    @Parameter(description = "Catalogue of Life id of the taxon.", example = "3W7ZK") @PathVariable taxonId: String,
    @Parameter(description = "Maximum number of observations to ingest.", example = "10")
    @RequestParam(defaultValue = "10") limit: Int,
  ): ResponseEntity<*> =
    // Same contract as before (the generated SDK exposes this endpoint), but the operation is now
    // the guarded refresh with force = true: it can also repair cached licences. `limit` bounds
    // the number of *new* observations for this call.
    observationApi.refreshTaxonMedia(
      RefreshTaxonMediaCommand(taxonId = taxonId, force = true, maxNewObservations = limit)
    )
      .fold(
        { it.toErrorResponse() },
        { ResponseEntity.ok(IngestObservationsDtoOut(taxonId = it.taxonId, ingestedCount = it.observationsAdded)) },
      )
}

private fun ApplicationError.toErrorResponse(): ResponseEntity<ApplicationError> =
  ResponseEntity.status(
    when (this) {
      is NotFoundApplicationError -> HttpStatus.NOT_FOUND
      is ConflictApplicationError -> HttpStatus.CONFLICT
      is ValidationApplicationError -> HttpStatus.BAD_REQUEST
      is AuthorizationApplicationError -> HttpStatus.FORBIDDEN
      else -> HttpStatus.INTERNAL_SERVER_ERROR
    }
  ).body(this)
