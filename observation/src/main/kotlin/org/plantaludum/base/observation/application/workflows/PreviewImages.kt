package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.mappers.toDtoOut
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.domain.displayImage
import org.plantaludum.base.observation.domain.selectForDisplay
import org.plantaludum.common.workflow.WorkflowError

/**
 * The one cached image a species card shows, for each taxon of [taxonIds] that has one: the first
 * image of the quiz detail selection, so that a species shows the same photo on both screens.
 */
internal suspend fun FindObservationPort.findPreviewImages(taxonIds: List<String>): Either<WorkflowError, Map<String, MediaDtoOut>> {
  if (taxonIds.isEmpty()) return Either.Right(emptyMap())
  return findDisplayCandidates(taxonIds, perTaxon = 1).map { byTaxon ->
    taxonIds.mapNotNull { taxonId ->
      selectForDisplay(taxonId, emptyList(), emptyMap(), byTaxon[taxonId].orEmpty(), 1)
        .firstNotNullOfOrNull { it.displayImage()?.toDtoOut() }
        ?.let { taxonId to it }
    }.toMap()
  }
}
