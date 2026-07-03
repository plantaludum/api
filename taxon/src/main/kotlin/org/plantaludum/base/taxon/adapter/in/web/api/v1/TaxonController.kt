package org.plantaludum.base.taxon.adapter.`in`.web.api.v1

import org.plantaludum.base.taxon.adapter.`in`.web.V1TaxonPaths
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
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

@RestController
class TaxonController(
  private val taxonApi: TaxonApi,
) {

  @PostMapping(V1TaxonPaths.REGISTER_TAXON)
  @PreAuthorize(HasRole.ADMIN)
  suspend fun register(@RequestBody dto: TaxonDtoIn): ResponseEntity<*> =
    taxonApi.registerTaxon(RegisterTaxonCommand(dto))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(RegisterTaxonResponse(id = it.taxonId, taxonDto = it.taxonDto)) })

  @GetMapping(V1TaxonPaths.GET_TAXON)
  suspend fun getById(@PathVariable id: Long): ResponseEntity<*> =
    taxonApi.getTaxonWithId(GetTaxonWithIdQuery(id))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.taxonDto) })
}

private data class RegisterTaxonResponse(val id: Long, val taxonDto: TaxonDtoIn)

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
