package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import org.plantaludum.base.observation.application.port.`in`.DrawPhotosForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.quiz.application.port.`in`.GetQuizGamePhotosQuery
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.InvalidGamePhotosRequestError
import org.plantaludum.base.quiz.application.port.`in`.QuizGamePhotosDrawnEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizGamePhotosDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizGameSpeciesPhotosDtoOut
import org.plantaludum.common.application.error.ApplicationError

/**
 * The photos of one game on a quiz: a random draw per species, the photos already seen last.
 *
 * Reading the quiz goes through [GetQuizUseCase], so the photos have exactly the visibility rule
 * and the 404 of the quiz detail. Unlike the detail, the photos are the whole answer: a draw that
 * fails fails the request. The photos pinned by the author have no priority, because they would
 * come back at each game.
 */
internal class GetQuizGamePhotosUseCase(
  private val getQuizUseCase: GetQuizUseCase,
  private val observationApi: ObservationApi,
) {

  suspend fun execute(query: GetQuizGamePhotosQuery): Either<ApplicationError, QuizGamePhotosDrawnEvent> = either {
    ensure(query.photosPerSpecies in MIN_PHOTOS_PER_SPECIES..MAX_PHOTOS_PER_SPECIES) {
      InvalidGamePhotosRequestError(
        "photosPerSpecies must be between $MIN_PHOTOS_PER_SPECIES and $MAX_PHOTOS_PER_SPECIES, got ${query.photosPerSpecies}",
      )
    }
    val seen = query.seen.groupBy({ it.taxonId }, { it.photoIds }).mapValues { (_, ids) -> ids.flatten() }
    seen.forEach { (taxonId, ids) ->
      ensure(ids.size <= MAX_SEEN_PER_SPECIES) {
        InvalidGamePhotosRequestError("At most $MAX_SEEN_PER_SPECIES seen photos per species, got ${ids.size} for $taxonId")
      }
    }

    val quiz = getQuizUseCase.execute(GetQuizWithIdQuery(query.quizId, query.callerId)).bind().quizDto
    val taxonIds = quiz.species.map { it.taxonId }.distinct()
    val drawn = observationApi.drawPhotosForTaxa(
      DrawPhotosForTaxaQuery(taxonIds, query.photosPerSpecies, seen.filterKeys { it in taxonIds }),
    ).bind().byTaxon

    QuizGamePhotosDrawnEvent(
      QuizGamePhotosDtoOut(taxonIds.map { QuizGameSpeciesPhotosDtoOut(it, drawn[it].orEmpty()) }),
    )
  }

  private companion object {
    const val MIN_PHOTOS_PER_SPECIES = 1
    const val MAX_PHOTOS_PER_SPECIES = 6
    const val MAX_SEEN_PER_SPECIES = 500
  }
}
