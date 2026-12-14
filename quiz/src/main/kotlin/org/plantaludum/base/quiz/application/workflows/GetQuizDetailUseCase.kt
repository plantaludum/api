package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsDto
import org.plantaludum.base.quiz.application.mappers.toDetailDtoOut
import org.plantaludum.base.quiz.application.port.`in`.GetQuizDetailQuery
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizDetailRetrievedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.types.LanguagePreference

/**
 * The quiz detail: the quiz, its species with their names, and up to three observations per
 * species, each with one image and the facts of the information panel.
 *
 * Reading the quiz goes through [GetQuizUseCase], so the detail has exactly the same visibility
 * rule and the same 404 as `GET /quizzes/{id}`. Loading the quiz and resolving friends are the
 * only failures of the request; names, author and observations are decorations, and a failed
 * lookup leaves its part empty.
 */
internal class GetQuizDetailUseCase(
  private val getQuizUseCase: GetQuizUseCase,
  private val taxonApi: TaxonApi,
  private val userProfileApi: UserProfileApi,
  private val observationApi: ObservationApi,
) {

  suspend fun execute(query: GetQuizDetailQuery): Either<ApplicationError, QuizDetailRetrievedEvent> = either {
    val quiz = getQuizUseCase.execute(GetQuizWithIdQuery(query.quizId, query.callerId)).bind().quizDto
    val taxonIds = quiz.species.map { it.taxonId }.distinct()
    val taxa = fetchTaxa(taxonIds, query.language)
    val authorName = fetchAuthorName(quiz)
    val observations = fetchObservations(quiz, taxonIds, fetchableTaxonIds = taxa.keys)
    QuizDetailRetrievedEvent(quiz.toDetailDtoOut(taxa, authorName, observations))
  }

  /**
   * Registered taxa only: an unregistered id is absent from the answer. A failed lookup gives no
   * names, and also no taxon that GBIF may be asked about.
   */
  private suspend fun fetchTaxa(taxonIds: List<String>, language: LanguagePreference): Map<String, TaxonDtoOut> {
    if (taxonIds.isEmpty()) return emptyMap()
    return taxonApi.getTaxaWithIds(GetTaxaWithIdsQuery(taxonIds, language)).fold({ emptyMap() }, { it.taxa })
  }

  // The editorial author has no account and a system-generated quiz has no author.
  private suspend fun fetchAuthorName(quiz: QuizDtoOut): String? {
    if (quiz.type != QuizType.USER_REGISTERED) return null
    val author = quiz.author ?: return null
    return userProfileApi.getUsernames(GetUsernamesQuery(setOf(author))).fold({ null }, { it.usernames[author] })
  }

  /**
   * Only taxa that the taxon module knows may be filled from GBIF. Quiz ids that are not
   * registered taxa, such as the demo seeder ids 1 to 4 (GBIF keys of whole kingdoms), never
   * reach GBIF. A failed lookup leaves every species without observations.
   */
  private suspend fun fetchObservations(
    quiz: QuizDtoOut,
    taxonIds: List<String>,
    fetchableTaxonIds: Set<String>,
  ): Map<String, TaxonObservationsDto> {
    if (taxonIds.isEmpty()) return emptyMap()
    val pinned = quiz.species.groupBy { it.taxonId }.mapValues { (_, species) -> species.flatMap { it.observationIds } }
    return observationApi.getObservationsForTaxa(
      GetObservationsForTaxaQuery(
        taxonIds = taxonIds,
        fetchableTaxonIds = fetchableTaxonIds,
        pinned = pinned.filterValues { it.isNotEmpty() },
        perTaxon = OBSERVATIONS_PER_SPECIES,
      ),
    ).fold({ emptyMap() }, { it.byTaxon })
  }

  private companion object {
    const val OBSERVATIONS_PER_SPECIES = 3
  }
}
