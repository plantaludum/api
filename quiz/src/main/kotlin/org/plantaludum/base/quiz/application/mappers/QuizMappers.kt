package org.plantaludum.base.quiz.application.mappers

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSearchPageDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSpeciesDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizTaxonDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.SystemGeneratedQuiz
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors

internal fun Quiz.toDtoOut(
  taxonPreviews: Map<Long, MediaDtoOut> = emptyMap(),
  taxa: Map<Long, QuizTaxonDtoOut> = emptyMap(),
  authorNames: Map<String, String> = emptyMap(),
): QuizDtoOut = QuizDtoOut(
  id = id.value,
  name = name.value,
  type = when (this) {
    is UserRegisteredQuiz -> QuizType.USER_REGISTERED
    is EditorialQuiz -> QuizType.EDITORIAL
    is SystemGeneratedQuiz -> QuizType.SYSTEM_GENERATED
  },
  visibility = visibility.name,
  author = when (this) {
    is UserRegisteredQuiz -> author.value
    is EditorialQuiz -> author.value
    is SystemGeneratedQuiz -> null
  },
  assignedTo = when (this) {
    is SystemGeneratedQuiz -> assignedTo.value
    is UserRegisteredQuiz -> null
    is EditorialQuiz -> null
  },
  species = species.map { s ->
    QuizSpeciesDtoOut(
      s.taxonId.value,
      s.observations.map { it.value },
      preview = taxonPreviews[s.taxonId.value],
      taxon = taxa[s.taxonId.value],
    )
  },
  createdAt = createdAt,
  updatedAt = updatedAt,
  // EXP-02C (Q5=B): only a community quiz has a name; the editorial author has no account and is
  // never looked up, a system-generated quiz has no author at all.
  authorName = when (this) {
    is UserRegisteredQuiz -> authorNames[author.value]
    is EditorialQuiz -> null
    is SystemGeneratedQuiz -> null
  },
)

internal fun TaxonDtoOut.toQuizTaxonDtoOut(): QuizTaxonDtoOut =
  QuizTaxonDtoOut(
    id = id,
    scientificName = scientificName,
    classification = classification,
    vernacularName = vernacularName,
  )

/**
 * Strict relay of [PagedResult]'s five fields into the concrete page contract: nothing is
 * recomputed, so the announced envelope can never drift from what the runtime selected.
 */
internal fun PagedResult<QuizDtoOut>.toPageDtoOut(): QuizSearchPageDtoOut = QuizSearchPageDtoOut(
  items = items,
  page = page,
  size = size,
  totalElements = totalElements,
  totalPages = totalPages,
)

/** Parse a client-supplied enum string, raising a validation error instead of throwing. */
context(raise: Raise<ValidationErrors>)
internal inline fun <reified E : Enum<E>> parseQuizEnum(value: String): E =
  runCatching { enumValueOf<E>(value) }.getOrElse {
    raise.raise(nonEmptyListOf(ValidationError("Invalid ${E::class.simpleName} value: '$value'")))
  }
