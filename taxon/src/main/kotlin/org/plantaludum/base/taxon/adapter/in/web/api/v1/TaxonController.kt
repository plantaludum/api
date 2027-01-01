package org.plantaludum.base.taxon.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.taxon.adapter.`in`.web.V1TaxonPaths
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.MAX_EXCLUDED_TAXA
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaPort
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut
import org.plantaludum.base.taxon.application.port.`in`.TaxonSearchPageDtoOut
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNamesDtoOut
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNamesPort
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonVernacularNamesQuery
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.AuthorizationApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.security.auth.CurrentUser
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.web.ACCEPT_LANGUAGE_DESCRIPTION
import org.plantaludum.common.web.ACCEPT_LANGUAGE_HEADER
import org.plantaludum.common.web.varyByLanguage
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "taxa", description = "Read and search taxa of the Catalogue of Life referential.")
@RestController
class TaxonController internal constructor(
  private val taxonApi: TaxonApi,
  private val searchTaxaPort: SearchTaxaPort,
  private val vernacularNamesPort: TaxonVernacularNamesPort,
) {

  // Declared before getById for readability only: Spring prefers the literal `/search` segment
  // over the `{id}` template whatever the declaration order.
  @Operation(
    operationId = "searchTaxons",
    summary = "Search registered taxa by name",
    description = "Finds species by their canonical scientific name, their vernacular names in the " +
      "requested languages and their English names, ignoring case and accents. All the words of the " +
      "term must be in the same name, either as word beginnings or, when a word has at least 3 " +
      "characters, as fragments. Sorted by match quality (exact name, name beginning, word " +
      "beginnings, fragments), then shortest matching name, canonical name and id. " +
      "Each result carries at most one preview image from the cache. The search never waits for GBIF: " +
      "a result without image can be PENDING, then getTaxaPreviews serves its image. " +
      "Authenticated, no specific role.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "A page of matching taxa; empty when nothing matches.",
    content = [Content(schema = Schema(implementation = TaxonSearchPageDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "400",
    description = "`q` is shorter than 2 characters after trimming, more than " +
      "$MAX_EXCLUDED_TAXA taxa are excluded, or an excluded id is not a taxon id.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(responseCode = "401", description = "No valid token.")
  @GetMapping(V1TaxonPaths.SEARCH_TAXA)
  suspend fun search(
    @CurrentUser user: AuthenticatedUser,
    @Parameter(description = "Search term, at least 2 characters after trimming.", example = "coquelicot")
    @RequestParam q: String,
    @Parameter(description = "Zero-based page index.")
    @RequestParam(required = false, defaultValue = "0") page: Int,
    @Parameter(description = "Page size (clamped to 1..100).")
    @RequestParam(required = false, defaultValue = "20") size: Int,
    @Parameter(
      description = "Taxon ids to leave out of the results, at most $MAX_EXCLUDED_TAXA. They are " +
        "removed before pagination, so `totalElements` counts what remains. Unknown ids are ignored.",
    )
    @RequestParam(required = false) excludeTaxonIds: List<String>?,
    @Parameter(
      description = "Attach a preview image and its status to each result, and fetch missing images " +
        "in the background. False: no image is read or fetched.",
    )
    @RequestParam(required = false, defaultValue = "true") includePreview: Boolean,
    @Parameter(description = ACCEPT_LANGUAGE_DESCRIPTION)
    @RequestHeader(ACCEPT_LANGUAGE_HEADER, required = false) acceptLanguage: String?,
  ): ResponseEntity<*> =
    searchTaxaPort.searchTaxa(
      SearchTaxaQuery(
        term = q,
        requesterKey = user.id,
        includePreview = includePreview,
        excludedTaxonIds = excludeTaxonIds.orEmpty().toSet(),
        page = PageQuery(page = page, size = size),
        language = LanguagePreference.fromAcceptLanguage(acceptLanguage),
      ),
    ).fold({ it.toErrorResponse() }, { ResponseEntity.ok().varyByLanguage().body(it.result) })

  @Operation(
    operationId = "getTaxon",
    summary = "Get a taxon by id",
    description = "Returns a taxon of any rank, with its full scientific name, its classification and one " +
      "vernacular name, by its Catalogue of Life id. Not paginated. " +
      "Public: no token is needed, and the answer is the same with one, whatever the roles. " +
      "Limited to 60 requests per minute per client address, over all taxa.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The requested taxon.",
    content = [Content(schema = Schema(implementation = TaxonDtoOut::class))],
  )
  @ApiResponse(responseCode = "401", description = "A token was sent and it is invalid or expired.", content = [Content()])
  @ApiResponse(
    responseCode = "404",
    description = "No taxon of the referential has this id, or it cannot be a taxon id (code `TAXON_NOT_FOUND`).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "429",
    description = "Too many requests from this client address (code `TOO_MANY_REQUESTS`). The `Retry-After` " +
      "header gives the seconds to wait.",
    headers = [Header(name = HttpHeaders.RETRY_AFTER, description = "Seconds to wait before the next request.", schema = Schema(type = "integer"))],
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1TaxonPaths.GET_TAXON)
  suspend fun getById(
    @Parameter(description = "Catalogue of Life id of the taxon.", example = "3W7ZK") @PathVariable id: String,
    @Parameter(description = ACCEPT_LANGUAGE_DESCRIPTION)
    @RequestHeader(ACCEPT_LANGUAGE_HEADER, required = false) acceptLanguage: String?,
  ): ResponseEntity<*> =
    taxonApi.getTaxonWithId(GetTaxonWithIdQuery(id, LanguagePreference.fromAcceptLanguage(acceptLanguage)))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok().varyByLanguage().body(it.taxonDto) })

  @Operation(
    operationId = "getTaxonVernacularNames",
    summary = "Get all the vernacular names of a taxon",
    description = "Returns every vernacular name kept for a taxon of any rank, in every language, grouped by " +
      "language. Names without a known language are not served. Not paginated: the whole list is in one " +
      "response. Order of the groups: the requested languages in the order of the request, then English when " +
      "it was not requested, then the other languages by language code. Order in a group: the preferred name, " +
      "then alphabetical order, an accented letter sorting with its base letter. " +
      "Public: no token is needed, and the answer is the same with one, whatever the roles. " +
      "Limited to 60 requests per minute per client address, over all taxa.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The names of the taxon; `groups` is empty when the taxon has no name.",
    headers = [Header(name = HttpHeaders.VARY, description = "`Accept-Language`: the order of the groups depends on it.", schema = Schema(type = "string"))],
    content = [Content(schema = Schema(implementation = TaxonVernacularNamesDtoOut::class))],
  )
  @ApiResponse(responseCode = "401", description = "A token was sent and it is invalid or expired.", content = [Content()])
  @ApiResponse(
    responseCode = "404",
    description = "No taxon of the referential has this id, or it cannot be a taxon id (code `TAXON_NOT_FOUND`).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "429",
    description = "Too many requests from this client address (code `TOO_MANY_REQUESTS`). The `Retry-After` " +
      "header gives the seconds to wait.",
    headers = [Header(name = HttpHeaders.RETRY_AFTER, description = "Seconds to wait before the next request.", schema = Schema(type = "integer"))],
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1TaxonPaths.GET_TAXON_VERNACULAR_NAMES)
  suspend fun getVernacularNames(
    @Parameter(description = "Catalogue of Life id of the taxon.", example = "3W7ZK") @PathVariable id: String,
    @Parameter(
      description = "Languages that come first in the answer, as a BCP 47 weighted list. It changes the order " +
        "of the groups only: every language is served. Never causes a 400.",
    )
    @RequestHeader(ACCEPT_LANGUAGE_HEADER, required = false) acceptLanguage: String?,
  ): ResponseEntity<*> =
    vernacularNamesPort.getVernacularNames(
      GetTaxonVernacularNamesQuery(id, LanguagePreference.fromAcceptLanguage(acceptLanguage)),
    ).fold({ it.toErrorResponse() }, { ResponseEntity.ok().varyByLanguage().body(it.result) })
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
