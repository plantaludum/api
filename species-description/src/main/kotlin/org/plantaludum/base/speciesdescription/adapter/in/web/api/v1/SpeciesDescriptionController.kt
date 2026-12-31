package org.plantaludum.base.speciesdescription.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.speciesdescription.adapter.`in`.web.V1SpeciesDescriptionPaths
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaRead
import org.plantaludum.base.speciesdescription.application.port.`in`.GetDescriptionSchemaQuery
import org.plantaludum.base.speciesdescription.application.port.`in`.GetTaxonDescriptionQuery
import org.plantaludum.base.speciesdescription.application.port.`in`.SpeciesDescriptionReadApi
import org.plantaludum.base.speciesdescription.application.port.`in`.TaxonDescriptionDtoOut
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.types.LanguagePreference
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

private const val LANGUAGE_DESCRIPTION =
  "Languages for the labels, as a BCP 47 weighted list. Each text is served in the first requested " +
    "language that has it, else in French. Never causes a 400."

@Tag(name = "species-descriptions", description = "Structured descriptions of taxa and the schema that defines them.")
@RestController
class SpeciesDescriptionController(
  private val readApi: SpeciesDescriptionReadApi,
) {

  @Operation(
    operationId = "getTaxonDescription",
    summary = "Get the description of a taxon",
    description = "Returns the description of a taxon of any rank as a tree: the nodes of the description " +
      "schema that lead to a value, in the order of the schema, the items of a list in the order of their " +
      "index. Each value carries its sources and its verification state. Only the values the current schema " +
      "defines are served and counted, and photos are never served. A taxon without a value, and any taxon " +
      "while no schema is loaded, gives empty `sections`. Not paginated. Public: no token is needed, and the " +
      "content is the same with one. Rate limited per client address, over all taxa together.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The description; `sections` is empty when the taxon has no value.",
    headers = [Header(name = HttpHeaders.VARY, description = "`Accept-Language`: the labels depend on it.", schema = Schema(type = "string"))],
    content = [Content(schema = Schema(implementation = TaxonDescriptionDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "400",
    description = "`verification` is not `all`, `verified` or `unverified` (code `INVALID_VERIFICATION_FILTER`).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(responseCode = "401", description = "A token was sent and it is invalid or expired.", content = [Content()])
  @ApiResponse(
    responseCode = "404",
    description = "No taxon of the referential has this id, or it cannot be a taxon id (code `TAXON_NOT_FOUND`).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "429",
    description = "Too many requests from this client address (TOO_MANY_REQUESTS). The `Retry-After` " +
      "header gives the seconds to wait.",
    headers = [Header(name = HttpHeaders.RETRY_AFTER, description = "Seconds to wait before the next request.", schema = Schema(type = "integer"))],
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1SpeciesDescriptionPaths.TAXON_DESCRIPTION)
  suspend fun getTaxonDescription(
    @Parameter(description = "Catalogue of Life id of the taxon.", example = "3W7ZK") @PathVariable id: String,
    @Parameter(
      description = "Keeps the values in this verification state and the nodes that lead to them. " +
        "`filledCount` and `verifiedCount` always count the whole description.",
      schema = Schema(allowableValues = ["all", "verified", "unverified"], defaultValue = "all"),
    )
    @RequestParam(required = false) verification: String?,
    @Parameter(description = LANGUAGE_DESCRIPTION)
    @RequestHeader(ACCEPT_LANGUAGE_HEADER, required = false) acceptLanguage: String?,
  ): ResponseEntity<*> =
    readApi.getTaxonDescription(
      GetTaxonDescriptionQuery(id, verification, LanguagePreference.fromAcceptLanguage(acceptLanguage)),
    ).fold({ it.toErrorResponse() }, { ResponseEntity.ok().varyByLanguage().body(it) })

  @Operation(
    operationId = "getDescriptionSchema",
    summary = "Get the description schema",
    description = "Returns the current description schema as a tree, in the order of the Botascopia scheme, " +
      "with its labels, help texts and input hints. The response is large and changes only when a schema is " +
      "loaded or a text changes: send the `ETag` of a previous response in `If-None-Match` to get a 304 while " +
      "nothing changed. The `ETag` depends on the requested languages. Not paginated. Public: no token is " +
      "needed, and the content is the same with one. Rate limited per client address; a 304 counts too.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The current schema.",
    headers = [
      Header(name = HttpHeaders.ETAG, description = "Changes with the schema version, its texts and the served languages.", schema = Schema(type = "string")),
      Header(name = HttpHeaders.VARY, description = "`Accept-Language`: the texts depend on it.", schema = Schema(type = "string")),
    ],
    content = [Content(schema = Schema(implementation = DescriptionSchemaDtoOut::class))],
  )
  @ApiResponse(
    responseCode = "304",
    description = "`If-None-Match` holds the current `ETag`: no body.",
    content = [Content()],
  )
  @ApiResponse(responseCode = "401", description = "A token was sent and it is invalid or expired.", content = [Content()])
  @ApiResponse(
    responseCode = "404",
    description = "No schema is loaded (code `DESCRIPTION_SCHEMA_NOT_FOUND`).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @ApiResponse(
    responseCode = "429",
    description = "Too many requests from this client address (TOO_MANY_REQUESTS). The `Retry-After` " +
      "header gives the seconds to wait.",
    headers = [Header(name = HttpHeaders.RETRY_AFTER, description = "Seconds to wait before the next request.", schema = Schema(type = "integer"))],
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(V1SpeciesDescriptionPaths.DESCRIPTION_SCHEMA)
  suspend fun getDescriptionSchema(
    @Parameter(description = LANGUAGE_DESCRIPTION)
    @RequestHeader(ACCEPT_LANGUAGE_HEADER, required = false) acceptLanguage: String?,
    @Parameter(description = "Entity tags of the schema the client already holds.")
    @RequestHeader(HttpHeaders.IF_NONE_MATCH, required = false) ifNoneMatch: String?,
  ): ResponseEntity<*> =
    readApi.getDescriptionSchema(
      GetDescriptionSchemaQuery(LanguagePreference.fromAcceptLanguage(acceptLanguage), entityTags(ifNoneMatch)),
    ).fold(
      { it.toErrorResponse() },
      { read ->
        val quoted = "\"${read.entityTag}\""
        when (read) {
          is DescriptionSchemaRead.NotModified ->
            ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(quoted).varyByLanguage().build<Unit>()
          is DescriptionSchemaRead.Found ->
            ResponseEntity.ok().eTag(quoted).varyByLanguage().body(read.schema)
        }
      },
    )
}

/** The tags of an `If-None-Match` header, without quotes and without the weak marker. */
private fun entityTags(header: String?): List<String> =
  header.orEmpty().split(',')
    .map { it.trim().removePrefix("W/").removeSurrounding("\"") }
    .filter { it.isNotEmpty() }

private fun ApplicationError.toErrorResponse(): ResponseEntity<ApplicationError> =
  ResponseEntity.status(
    when (this) {
      is NotFoundApplicationError -> HttpStatus.NOT_FOUND
      is ValidationApplicationError -> HttpStatus.BAD_REQUEST
      else -> HttpStatus.INTERNAL_SERVER_ERROR
    }
  ).body(this)
