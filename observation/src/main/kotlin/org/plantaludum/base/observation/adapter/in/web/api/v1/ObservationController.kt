package org.plantaludum.base.observation.adapter.`in`.web.api.v1

import org.plantaludum.base.observation.adapter.`in`.web.V1ObservationPaths
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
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
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class ObservationController(
  private val observationApi: ObservationApi,
) {

  /**
   * Read-through cache lookup, not a taxon-existence check: an unknown or
   * not-yet-registered [taxonId] simply yields an empty list (GBIF's search
   * returns nothing for it too) rather than a 404 -- there's no cheap local
   * way to tell "not a real taxon" apart from "no images yet", and both
   * cases have the same reasonable response.
   */
  @GetMapping(V1ObservationPaths.GET_IMAGES)
  suspend fun getImages(
    @PathVariable taxonId: Long,
    @RequestParam(defaultValue = "12") limit: Int,
  ): ResponseEntity<*> =
    observationApi.getImagesForTaxon(GetImagesForTaxonQuery(taxonId = taxonId, limit = limit))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.images) })

  /** Manual/forced refresh -- operational control, not something a regular user should trigger at will. */
  @PostMapping(V1ObservationPaths.INGEST_OBSERVATIONS)
  @PreAuthorize(HasRole.ADMIN)
  suspend fun ingest(
    @PathVariable taxonId: Long,
    @RequestParam(defaultValue = "10") limit: Int,
  ): ResponseEntity<*> =
    observationApi.ingestObservationsForTaxon(IngestObservationsForTaxonCommand(taxonId = taxonId, limit = limit))
      .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it) })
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
