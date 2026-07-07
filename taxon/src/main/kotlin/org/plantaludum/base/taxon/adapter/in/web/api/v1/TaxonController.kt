package org.plantaludum.base.taxon.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.taxon.adapter.`in`.web.V1TaxonPaths
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.AuthorizationApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@Tag(name = "taxa", description = "Register and read taxa backed by the GBIF taxonomy.")
@RestController
class TaxonController(
  private val taxonApi: TaxonApi,
) {

  @Operation(
    operationId = "registerTaxon",
    summary = "Register a taxon",
    description = "Registers a taxon from its GBIF backbone data. Admin only.",
  )
  @ApiResponse(
    responseCode = "200",
    description = "The registered taxon.",
    content = [Content(schema = Schema(implementation = RegisterTaxonResponse::class))],
  )
  @ApiResponse(
    responseCode = "409",
    description = "A taxon with this GBIF key already exists.",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @PostMapping(V1TaxonPaths.REGISTER_TAXON)
  @PreAuthorize(HasRole.ADMIN)
  suspend fun register(@RequestBody dto: TaxonDtoIn): ResponseEntity<*> =
    taxonApi.registerTaxon(RegisterTaxonCommand(dto))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(RegisterTaxonResponse(id = it.taxonId, taxonDto = it.taxonDto)) })

  @Operation(
    operationId = "getTaxon",
    summary = "Get a taxon by id",
    description = "Returns a taxon and its classification by its id (GBIF usage key).",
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
    @Parameter(description = "Taxon id (GBIF usage key).", example = "5386231") @PathVariable id: Long,
  ): ResponseEntity<*> =
    taxonApi.getTaxonWithId(GetTaxonWithIdQuery(id))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.taxonDto) })
}

@Schema(description = "Result of registering a taxon.")
internal data class RegisterTaxonResponse(
  @get:Schema(description = "Id assigned to the taxon (its GBIF usage key).", example = "5386231")
  val id: Long,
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
