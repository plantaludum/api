package org.plantaludum.base.taxon.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.taxon.adapter.`in`.web.V1TaxonPaths
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.MAX_EXCLUDED_TAXA
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaPort
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut
import org.plantaludum.base.taxon.application.port.`in`.TaxonSearchPageDtoOut
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.HasRole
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
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "taxa", description = "Register, read and search taxa of the Catalogue of Life referential.")
@RestController
class TaxonController internal constructor(
  private val taxonApi: TaxonApi,
  private val searchTaxaPort: SearchTaxaPort,
) {

  @Operation(
    operationId = "registerTaxon",
    summary = "Register a taxon",
    description = "Registers one taxon of the Catalogue of Life outside of the referential ingestion. " +
      "The rank is stored in lowercase. Admin only.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The registered taxon.",
    content = [Content(schema = Schema(implementation = RegisterTaxonResponse::class))],
  )
  @ApiResponse(
    responseCode = "409",
    description = "A taxon with this id already exists.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @PostMapping(V1TaxonPaths.REGISTER_TAXON)
  @PreAuthorize(HasRole.ADMIN)
  suspend fun register(@RequestBody dto: TaxonDtoIn): ResponseEntity<*> =
    taxonApi.registerTaxon(RegisterTaxonCommand(dto))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(RegisterTaxonResponse(id = it.taxonId, taxonDto = it.taxonDto)) })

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
    description = "Returns a taxon and its classification by its Catalogue of Life id.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The requested taxon.",
    content = [Content(schema = Schema(implementation = TaxonDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "404",
    description = "No taxon with this id.",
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
}

@Schema(description = "Result of registering a taxon.")
internal data class RegisterTaxonResponse(
  @get:Schema(description = "Catalogue of Life id of the registered taxon.", example = "3W7ZK")
  val id: String,
  val taxonDto: TaxonDtoIn,
)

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
