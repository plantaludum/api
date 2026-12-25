package org.plantaludum.base.quiz.application.mappers

import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsDto
import org.plantaludum.base.quiz.application.port.`in`.QuizDetailDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizDetailSpeciesDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut

/** A species without an observations entry (failed or skipped lookup) is UNAVAILABLE and empty. */
internal fun QuizDtoOut.toDetailDtoOut(
  taxa: Map<String, TaxonDtoOut>,
  authorName: String?,
  observations: Map<String, TaxonObservationsDto>,
): QuizDetailDtoOut = QuizDetailDtoOut(
  id = id,
  name = name,
  type = type,
  visibility = visibility,
  authorName = authorName,
  createdAt = createdAt,
  species = species.map { s ->
    val taxon = taxa[s.taxonId]
    val served = observations[s.taxonId]
    QuizDetailSpeciesDtoOut(
      taxonId = s.taxonId,
      scientificName = taxon?.scientificName,
      vernacularName = taxon?.vernacularName,
      observationsStatus = served?.status ?: ObservationsAvailability.UNAVAILABLE,
      observations = served?.observations.orEmpty(),
    )
  },
  // The editorial author is an internal account, so only a community quiz names its author.
  authorId = author.takeIf { type == QuizType.USER_REGISTERED },
  language = language,
)
